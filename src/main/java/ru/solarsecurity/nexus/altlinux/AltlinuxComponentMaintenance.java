package ru.example.nexus.altlinux;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.inject.Inject;
import javax.inject.Named;

import org.sonatype.nexus.common.entity.EntityId;
import org.sonatype.nexus.repository.storage.Asset;
import org.sonatype.nexus.repository.storage.Bucket;
import org.sonatype.nexus.repository.storage.Component;
import org.sonatype.nexus.repository.storage.DefaultComponentMaintenanceImpl;
import org.sonatype.nexus.repository.storage.StorageFacet;
import org.sonatype.nexus.repository.storage.StorageTx;
import org.sonatype.nexus.transaction.Transactional;
import org.sonatype.nexus.transaction.UnitOfWork;

@Named(AltlinuxFormat.NAME)
public class AltlinuxComponentMaintenance
    extends DefaultComponentMaintenanceImpl
{
  private static final Pattern RPM_PATH =
      Pattern.compile("^/?([^/]+)/RPMS\\.([^/]+)/([^/]+\\.rpm)$");

  private final AltlinuxIndexScheduler scheduler;

  @Inject
  public AltlinuxComponentMaintenance(final AltlinuxIndexScheduler scheduler) {
    this.scheduler = scheduler;
  }

  @Override
  protected Set<String> deleteAssetTx(final EntityId assetId, final boolean deleteBlobs) {
    StorageFacet storageFacet = getRepository().facet(StorageFacet.class);
    Set<String> deleted = Transactional.operation
        .withDb(storageFacet.txSupplier())
        .call(() -> {
          StorageTx tx = UnitOfWork.currentTx();
          Bucket bucket = tx.findBucket(getRepository());
          Asset asset = tx.findAsset(assetId, bucket);
          EntityId componentId = (asset != null) ? asset.componentId() : null;

          Set<String> names = super.deleteAssetTx(assetId, deleteBlobs);

          if (componentId != null) {
            Component comp = tx.findComponent(componentId);
            if (comp != null && !tx.browseAssets(comp).iterator().hasNext()) {
              tx.deleteComponent(comp, deleteBlobs);
            }
          }
          return names;
        });

    for (String assetName : deleted) {
      Matcher m = RPM_PATH.matcher(assetName);
      if (m.matches()) {
        scheduler.markDirty(getRepository(), m.group(1), m.group(2), true);
      }
    }
    return deleted;
  }

  @Override
  protected DeletionResult deleteComponentTx(final EntityId componentId, final boolean deleteBlobs) {
    StorageFacet storageFacet = getRepository().facet(StorageFacet.class);
    DeletionResult result = Transactional.operation
        .withDb(storageFacet.txSupplier())
        .call(() -> super.deleteComponentTx(componentId, deleteBlobs));

    for (String assetName : result.getAssets()) {
      Matcher m = RPM_PATH.matcher(assetName);
      if (m.matches()) {
        scheduler.markDirty(getRepository(), m.group(1), m.group(2), true);
      }
    }
    return result;
  }
}
