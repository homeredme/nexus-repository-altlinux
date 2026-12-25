package ru.example.nexus.altlinux;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.sonatype.nexus.repository.Repository;
import org.sonatype.nexus.repository.rest.UploadDefinitionExtension;
import org.sonatype.nexus.repository.security.ContentPermissionChecker;
import org.sonatype.nexus.repository.security.VariableResolverAdapter;
import org.sonatype.nexus.repository.upload.AssetUpload;
import org.sonatype.nexus.repository.upload.ComponentUpload;
import org.sonatype.nexus.repository.upload.UploadDefinition;
import org.sonatype.nexus.repository.upload.UploadFieldDefinition;
import org.sonatype.nexus.repository.upload.UploadFieldDefinition.Type;
import org.sonatype.nexus.repository.upload.UploadHandlerSupport;
import org.sonatype.nexus.repository.upload.UploadRegexMap;
import org.sonatype.nexus.repository.upload.UploadResponse;
import org.sonatype.nexus.repository.view.Content;
import org.sonatype.nexus.repository.view.PartPayload;
import org.sonatype.nexus.repository.view.payloads.BytesPayload;

@Named(AltlinuxFormat.NAME)
@Singleton
public class AltlinuxUploadHandler
    extends UploadHandlerSupport
{
  private static final String FIELD_ARCH = "arch";
  private static final String FIELD_COMPONENT = "component";
  private static final String FIELD_FILENAME = "filename";
  private static final String RPM_ARCH_REGEX = ".*\\.([^.]+)\\.rpm$";

  private final ContentPermissionChecker contentPermissionChecker;
  private final VariableResolverAdapter variableResolverAdapter;
  private UploadDefinition definition;

  @Inject
  public AltlinuxUploadHandler(
      final ContentPermissionChecker contentPermissionChecker,
      @Named("simple") final VariableResolverAdapter variableResolverAdapter,
      final Set<UploadDefinitionExtension> uploadDefinitionExtensions)
  {
    super(uploadDefinitionExtensions);
    this.contentPermissionChecker = contentPermissionChecker;
    this.variableResolverAdapter = variableResolverAdapter;
  }

  @Override
  public ContentPermissionChecker contentPermissionChecker() {
    return contentPermissionChecker;
  }

  @Override
  public VariableResolverAdapter getVariableResolverAdapter() {
    return variableResolverAdapter;
  }

  @Override
  public UploadResponse handle(final Repository repository, final ComponentUpload upload)
      throws IOException
  {
    String explicitArch = upload.getFields().get(FIELD_ARCH);

    String component = upload.getFields().get(FIELD_COMPONENT);
    if (component == null || component.isBlank()) {
      Object configured = repository.getConfiguration()
          .attributes("altlinux")
          .get("defaultComponent");
      component = (configured instanceof String && !((String) configured).isBlank())
          ? (String) configured
          : "classic";
    }

    AltlinuxContentFacet facet = repository.facet(AltlinuxContentFacet.class);
    List<AssetUpload> assets = upload.getAssetUploads();
    List<Content> uploadedContents = new ArrayList<>(assets.size());
    List<String> uploadedPaths = new ArrayList<>(assets.size());
    String cleanComponent = component.trim();

    for (AssetUpload asset : assets) {
      PartPayload payload = asset.getPayload();
      String overrideName = asset.getFields().get(FIELD_FILENAME);
      String rawName = (overrideName != null && !overrideName.isBlank())
          ? overrideName
          : payload.getName();
      if (rawName == null || rawName.isBlank()) {
        throw new IOException("Uploaded RPM file name is empty");
      }

      String cleanName = rawName.trim();
      byte[] rpmBytes;
      try (InputStream in = payload.openInputStream()) {
        rpmBytes = in.readAllBytes();
      }
      String cleanArch = (explicitArch != null && !explicitArch.isBlank())
          ? explicitArch.trim()
          : AltlinuxPkglistBuilder.detectArch(rpmBytes, cleanName);

      if ("src".equals(cleanArch)) {
        cleanArch = "SRPMS";
      }

      BytesPayload buffered = new BytesPayload(rpmBytes, "application/x-rpm");
      uploadedContents.add(facet.putRpm(cleanArch, cleanComponent, cleanName, buffered, true));
      uploadedPaths.add(cleanArch + "/RPMS." + cleanComponent + "/" + cleanName);
    }

    return new UploadResponse(uploadedContents, uploadedPaths);
  }

  @Override
  public UploadDefinition getDefinition() {
    if (definition == null) {
      definition = getDefinition(
          AltlinuxFormat.NAME,
          false,
          List.of(
              new UploadFieldDefinition(
                  FIELD_ARCH,
                  "Architecture",
                  "Target RPM architecture (auto-filled from filename or RPM header)",
                  true,
                  Type.STRING,
                  null),
              new UploadFieldDefinition(
                  FIELD_COMPONENT,
                  "Component",
                  "Repository component (defaults to repository setting, e.g. classic)",
                  true,
                  Type.STRING,
                  null)
          ),
          Collections.emptyList(),
          new UploadRegexMap(RPM_ARCH_REGEX, FIELD_ARCH)
      );
    }
    return definition;
  }
}
