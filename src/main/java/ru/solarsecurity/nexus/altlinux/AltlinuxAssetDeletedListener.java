package ru.example.nexus.altlinux;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.Subscribe;
import org.sonatype.goodies.common.ComponentSupport;
import org.sonatype.nexus.common.event.EventAware;
import org.sonatype.nexus.repository.Repository;
import org.sonatype.nexus.repository.content.event.asset.AssetDeletedEvent;

import static com.google.common.base.Preconditions.checkNotNull;

@Named
@Singleton
public class AltlinuxAssetDeletedListener
    extends ComponentSupport
    implements EventAware, EventAware.Asynchronous
{
  private static final Pattern RPM_PATH =
      Pattern.compile("^/?([^/]+)/RPMS\\.([^/]+)/([^/]+\\.rpm)$");

  private final AltlinuxIndexScheduler scheduler;

  @Inject
  public AltlinuxAssetDeletedListener(final AltlinuxIndexScheduler scheduler) {
    this.scheduler = checkNotNull(scheduler);
  }

  @Subscribe
  @AllowConcurrentEvents
  public void on(final AssetDeletedEvent event) {
    Optional<Repository> repoOpt = event.getRepository();
    if (repoOpt.isEmpty()) {
      return;
    }

    Repository repository = repoOpt.get();
    if (!AltlinuxFormat.NAME.equals(repository.getFormat().getValue())) {
      return;
    }

    String assetPath = event.getAsset().path();
    Matcher m = RPM_PATH.matcher(assetPath);
    if (!m.matches()) {
      return;
    }

    if (scheduler.consumeSuppressedEvent(repository.getName(), assetPath)) {
      log.debug("Skipping suppressed AssetDeletedEvent for {}:{}", repository.getName(), assetPath);
      return;
    }

    String arch = m.group(1);
    String component = m.group(2);
    log.debug("Scheduling pkglist rebuild after asset deletion: {} ({}/{})",
        repository.getName(), arch, component);
    scheduler.markDirty(repository, arch, component, true);
  }
}
