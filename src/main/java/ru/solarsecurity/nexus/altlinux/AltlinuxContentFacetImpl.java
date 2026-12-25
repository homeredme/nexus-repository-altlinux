package ru.example.nexus.altlinux;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.Collections;

import javax.inject.Inject;
import javax.inject.Named;

import org.sonatype.nexus.blobstore.api.Blob;
import org.sonatype.nexus.blobstore.api.BlobRef;
import org.sonatype.nexus.common.collect.NestedAttributesMap;
import org.sonatype.nexus.common.hash.HashAlgorithm;
import org.sonatype.nexus.common.io.InputStreamSupplier;
import org.sonatype.nexus.repository.FacetSupport;
import org.sonatype.nexus.repository.storage.Asset;
import org.sonatype.nexus.repository.storage.Bucket;
import org.sonatype.nexus.repository.storage.StorageFacet;
import org.sonatype.nexus.repository.storage.StorageTx;
import org.sonatype.nexus.repository.view.Content;
import org.sonatype.nexus.repository.view.Payload;
import org.sonatype.nexus.repository.view.payloads.BytesPayload;
import org.sonatype.nexus.transaction.Transactional;
import org.sonatype.nexus.transaction.UnitOfWork;
import org.sonatype.nexus.repository.storage.Component;
import org.sonatype.nexus.repository.storage.Query;

import static com.google.common.base.Preconditions.checkNotNull;

@Named(AltlinuxFormat.NAME)
public class AltlinuxContentFacetImpl
    extends FacetSupport
    implements AltlinuxContentFacet
{
  private final AltlinuxIndexScheduler scheduler;
  private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

  @Inject
  public AltlinuxContentFacetImpl(final AltlinuxIndexScheduler scheduler) {
    this.scheduler = checkNotNull(scheduler);
  }

  @Override
  protected void doStop() throws Exception {
    scheduler.cancelForRepository(getRepository().getName());
    super.doStop();
  }

  @Override
  public Optional<Content> get(final String path) throws IOException {
    String normalized = normalizePath(path);
    if (normalized.isEmpty()) {
      return Optional.empty();
    }
    StorageFacet storageFacet = getRepository().facet(StorageFacet.class);
    return Transactional.operation
        .withDb(storageFacet.txSupplier())
        .throwing(IOException.class)
        .call(() -> {
          StorageTx tx = UnitOfWork.currentTx();
          Bucket bucket = tx.findBucket(getRepository());
          Asset asset = tx.findAssetWithProperty("name", normalized, bucket);
          if (asset == null || asset.blobRef() == null) {
            return Optional.empty();
          }
          Blob blob = tx.requireBlob(asset.blobRef());
          byte[] bytes;
          try (InputStream in = blob.getInputStream()) {
            bytes = in.readAllBytes();
          }
          String contentType = asset.contentType();
          if (contentType == null || contentType.isBlank()) {
            contentType = normalized.endsWith(".rpm")
                ? "application/x-rpm"
                : "application/octet-stream";
          }
          return Optional.of(new Content(new BytesPayload(bytes, contentType)));
        });
  }

  @Override
  public Content putRpm(
      final String arch,
      final String component,
      final String fileName,
      final Payload payload,
      final boolean scheduleDebounce) throws IOException
  {
    String relPath = normalizePath(arch + "/RPMS." + component + "/" + fileName);
    byte[] bytes;
    try (InputStream in = payload.openInputStream()) {
      bytes = in.readAllBytes();
    }

    saveBlobAsset(relPath, "application/x-rpm", bytes);
    scheduler.markDirty(getRepository(), arch, component, scheduleDebounce);
    return new Content(new BytesPayload(bytes, "application/x-rpm"));
  }

  @Override
  public boolean deleteRpm(
      final String arch,
      final String component,
      final String fileName,
      final boolean scheduleDebounce)
  {
    try {
      String relPath = normalizePath(arch + "/RPMS." + component + "/" + fileName);
      StorageFacet storageFacet = getRepository().facet(StorageFacet.class);
      boolean deleted = Transactional.operation
          .withDb(storageFacet.txSupplier())
          .call(() -> {
            StorageTx tx = UnitOfWork.currentTx();
            Bucket bucket = tx.findBucket(getRepository());
            Asset asset = tx.findAssetWithProperty("name", relPath, bucket);
            if (asset == null) {
              return false;
            }
            tx.deleteAsset(asset);
            return true;
          });
      if (deleted) {
        scheduler.markDirty(getRepository(), arch, component, scheduleDebounce);
      }
      return deleted;
    }
    catch (IOException e) {
      log.error("Invalid RPM path for deletion: {}/RPMS.{}/{}", arch, component, fileName, e);
      return false;
    }
  }

  @Override
  public void rebuildIndex(final String arch, final String component) throws IOException {
    ReentrantLock lock = locks.computeIfAbsent(arch + ":" + component, k -> new ReentrantLock());
    lock.lock();
    try {
      String prefix = normalizePath(arch + "/RPMS." + component) + "/";
      StorageFacet storageFacet = getRepository().facet(StorageFacet.class);

      List<AltlinuxPkglistBuilder.RpmInput> rpms = Transactional.operation
          .withDb(storageFacet.txSupplier())
          .throwing(IOException.class)
          .call(() -> {
            StorageTx tx = UnitOfWork.currentTx();
            Bucket bucket = tx.findBucket(getRepository());
            List<AltlinuxPkglistBuilder.RpmInput> list = new ArrayList<>();
            for (Asset asset : tx.browseAssets(bucket)) {
              String name = asset.name();
              if (name != null && name.startsWith(prefix) && name.endsWith(".rpm")) {
                String fileName = name.substring(prefix.length());
                if (fileName.indexOf('/') >= 0) {
                  continue;
                }
                BlobRef blobRef = asset.blobRef();
                if (blobRef == null) {
                  continue;
                }
                Blob blob = tx.requireBlob(blobRef);
                try (InputStream in = blob.getInputStream()) {
                  list.add(new AltlinuxPkglistBuilder.RpmInput(fileName, in.readAllBytes()));
                }
              }
            }
            return list;
          });

      log.info("Rebuilding ALT Linux index for {} ({}/{}): {} rpm(s)",
          getRepository().getName(), arch, component, rpms.size());

      NestedAttributesMap altAttrs = getRepository().getConfiguration().attributes("altlinux");
      Object rawSuite = altAttrs.get("suite");
      String suite = (rawSuite instanceof String && !((String) rawSuite).isBlank())
          ? (String) rawSuite
          : getRepository().getName();

      Map<String, byte[]> metaFiles =
          AltlinuxPkglistBuilder.buildBaseMetadata(arch, component, suite, rpms);

      Object rawKey = altAttrs.get("gpgKeypair");
      Object rawPass = altAttrs.get("gpgPassphrase");
      if (rawKey instanceof String && !((String) rawKey).isBlank()) {
        String keyText = (String) rawKey;
        String passphrase = (rawPass instanceof String) ? (String) rawPass : "";
        byte[] signedRelease = AltlinuxReleaseSigner.clearsign(
            metaFiles.get("release"), keyText, passphrase);
        metaFiles.put("release", signedRelease);
      }

      for (Map.Entry<String, byte[]> entry : metaFiles.entrySet()) {
        String relMeta = normalizePath(arch + "/base/" + entry.getKey());
        saveBlobAsset(relMeta, "application/octet-stream", entry.getValue());
        log.info("Saved ALT Linux metadata asset {} ({} bytes)", relMeta, entry.getValue().length);
      }
    }
    finally {
      lock.unlock();
    }
  }

   private void saveBlobAsset(
      final String normalizedPath,
      final String contentType,
      final byte[] data) throws IOException
  {
    int lastSlash = normalizedPath.lastIndexOf('/');
    String blobName = (lastSlash >= 0) ? normalizedPath.substring(lastSlash + 1) : normalizedPath;

    StorageFacet storageFacet = getRepository().facet(StorageFacet.class);
    Transactional.operation
        .withDb(storageFacet.txSupplier())
        .throwing(IOException.class)
        .run(() -> {
          StorageTx tx = UnitOfWork.currentTx();
          Bucket bucket = tx.findBucket(getRepository());
          Asset existing = tx.findAssetWithProperty("name", normalizedPath, bucket);
          if (existing != null) {
            tx.deleteAsset(existing);
          }

          Asset asset;
          if (normalizedPath.endsWith(".rpm")) {
            String group = (lastSlash > 0) ? normalizedPath.substring(0, lastSlash) : "";
            Component component = findOrCreateComponent(tx, bucket, group, blobName);
            asset = tx.createAsset(bucket, component);
          }
          else {
            asset = tx.createAsset(bucket, getRepository().getFormat());
          }

          asset.name(normalizedPath);
          asset.formatAttributes().set("path", normalizedPath);
          InputStreamSupplier streamSupplier = () -> new ByteArrayInputStream(data);
          tx.setBlob(
              asset,
              blobName,
              streamSupplier,
              HashAlgorithm.ALL_HASH_ALGORITHMS.values(),
              null,
              contentType,
              true);
          tx.saveAsset(asset);
        });
  }

  private Component findOrCreateComponent(
      final StorageTx tx,
      final Bucket bucket,
      final String group,
      final String name)
  {
    Iterable<Component> found = tx.findComponents(
        Query.builder()
            .where("group").eq(group)
            .and("name").eq(name)
            .build(),
        Collections.singletonList(getRepository()));
    for (Component c : found) {
      return c;
    }
    Component created = tx.createComponent(bucket, getRepository().getFormat())
        .group(group)
        .name(name);
    tx.saveComponent(created);
    return created;
  }

  private static String normalizePath(final String rawPath) throws IOException {
    checkNotNull(rawPath);
    String stripped = rawPath.startsWith("/") ? rawPath.substring(1) : rawPath;
    if (stripped.contains("..") || stripped.contains("\\")) {
      throw new IOException("Invalid repository path: " + rawPath);
    }
    return stripped;
  }
}
