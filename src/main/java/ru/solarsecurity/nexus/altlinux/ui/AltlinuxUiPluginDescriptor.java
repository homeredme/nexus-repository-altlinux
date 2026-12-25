package ru.example.nexus.altlinux.ui;

import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.sonatype.nexus.rapture.UiPluginDescriptorSupport;

@Named
@Singleton
public class AltlinuxUiPluginDescriptor
    extends UiPluginDescriptorSupport
{
  @Inject
  public AltlinuxUiPluginDescriptor() {
    super("nexus-repository-altlinux");
  }

  @Override
  public String getNamespace() {
    return "NX.altlinux";
  }

  @Override
  public List<String> getScripts(final boolean debug) {
    return List.of(
        "/static/rapture/nexus-repository-altlinux-prod.js?altv=3.67.1-11.2"
    );
  }
}
