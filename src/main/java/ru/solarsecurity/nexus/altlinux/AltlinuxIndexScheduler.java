package ru.example.nexus.altlinux;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import javax.annotation.PreDestroy;
import javax.inject.Named;
import javax.inject.Singleton;

import org.sonatype.goodies.common.ComponentSupport;
import org.sonatype.nexus.repository.Repository;

@Named
@Singleton
public class AltlinuxIndexScheduler
    extends ComponentSupport
{
  private static final Duration DEFAULT_DEBOUNCE = Duration.ofSeconds(10);

  private static final class TargetKey
  {
    private final String repoName;
    private final String arch;
    private final String component;

    TargetKey(final String repoName, final String arch, final String component) {
      this.repoName = repoName;
      this.arch = arch;
      this.component = component;
    }

    String repoName() {
      return repoName;
    }

    String arch() {
      return arch;
    }

    String component() {
      return component;
    }

    @Override
    public boolean equals(final Object o) {
      if (this == o) {
        return true;
      }
      if (!(o instanceof TargetKey)) {
        return false;
      }
      TargetKey that = (TargetKey) o;
      return repoName.equals(that.repoName)
          && arch.equals(that.arch)
          && component.equals(that.component);
    }

    @Override
    public int hashCode() {
      return Objects.hash(repoName, arch, component);
    }

    @Override
    public String toString() {
      return repoName + ":" + arch + "/" + component;
    }
  }

  private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(2, r -> {
    Thread t = new Thread(r, "altlinux-pkglist-rebuilder");
    t.setDaemon(true);
    return t;
  });

  private final ConcurrentHashMap<TargetKey, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();
  private final Set<TargetKey> dirty = ConcurrentHashMap.newKeySet();
  private final Set<String> suppressedEvents = ConcurrentHashMap.newKeySet();

  public void markDirty(
      final Repository repository,
      final String arch,
      final String component,
      final boolean scheduleDebounce)
  {
    TargetKey key = new TargetKey(repository.getName(), arch, component);
    dirty.add(key);

    if (!scheduleDebounce) {
      return;
    }

    long delayMs = resolveDebounce(repository).toMillis();
    pending.compute(key, (k, existing) -> {
      if (existing != null) {
        existing.cancel(false);
      }
      return executor.schedule(
          () -> runScheduled(repository, k),
          delayMs,
          TimeUnit.MILLISECONDS);
    });
  }

  public void rebuildNow(
      final Repository repository,
      final String arch,
      final String component) throws IOException
  {
    TargetKey key = new TargetKey(repository.getName(), arch, component);
    cancelPending(key);
    executeRebuild(repository, key);
  }

  public List<String> rebuildDirtyNow(final Repository repository) throws IOException {
    String repoName = repository.getName();
    List<TargetKey> targets = dirty.stream()
        .filter(k -> k.repoName().equals(repoName))
        .collect(Collectors.toList());

    List<String> rebuilt = new ArrayList<>(targets.size());
    for (TargetKey key : targets) {
      cancelPending(key);
      executeRebuild(repository, key);
      rebuilt.add(key.arch() + "/" + key.component());
    }
    return rebuilt;
  }

  public void suppressNextDeleteEvent(final String repoName, final String assetPath) {
    suppressedEvents.add(repoName + ":" + assetPath);
  }

  public boolean consumeSuppressedEvent(final String repoName, final String assetPath) {
    return suppressedEvents.remove(repoName + ":" + assetPath);
  }

  public void cancelForRepository(final String repoName) {
    pending.entrySet().removeIf(entry -> {
      if (entry.getKey().repoName().equals(repoName)) {
        entry.getValue().cancel(false);
        return true;
      }
      return false;
    });
    dirty.removeIf(k -> k.repoName().equals(repoName));
    suppressedEvents.removeIf(k -> k.startsWith(repoName + ":"));
  }

  private static Duration resolveDebounce(final Repository repository) {
    Object raw = repository.getConfiguration()
        .attributes("altlinux")
        .get("debounceSeconds");
    if (raw instanceof Number) {
      long seconds = ((Number) raw).longValue();
      if (seconds >= 1L) {
        return Duration.ofSeconds(seconds);
      }
    }
    return DEFAULT_DEBOUNCE;
  }

  private void runScheduled(final Repository repository, final TargetKey key) {
    pending.remove(key);
    try {
      executeRebuild(repository, key);
    }
    catch (IOException e) {
      log.error("Failed scheduled pkglist rebuild for {}", key, e);
      throw new UncheckedIOException(e);
    }
  }

  private void executeRebuild(final Repository repository, final TargetKey key) throws IOException {
    dirty.remove(key);
    AltlinuxContentFacet facet = repository.facet(AltlinuxContentFacet.class);
    facet.rebuildIndex(key.arch(), key.component());
  }

  private void cancelPending(final TargetKey key) {
    ScheduledFuture<?> future = pending.remove(key);
    if (future != null) {
      future.cancel(false);
    }
  }

  @PreDestroy
  public void shutdown() {
    executor.shutdownNow();
  }
}
