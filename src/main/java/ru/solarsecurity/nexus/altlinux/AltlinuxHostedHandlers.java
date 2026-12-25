package ru.example.nexus.altlinux;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import org.sonatype.nexus.repository.http.HttpResponses;
import org.sonatype.nexus.repository.view.Content;
import org.sonatype.nexus.repository.view.Context;
import org.sonatype.nexus.repository.view.Handler;
import org.sonatype.nexus.repository.view.Response;
import org.sonatype.nexus.repository.view.matchers.token.TokenMatcher;
import org.sonatype.nexus.repository.view.payloads.BytesPayload;

import static org.sonatype.nexus.repository.http.HttpResponses.noContent;
import static org.sonatype.nexus.repository.http.HttpResponses.notFound;
import static org.sonatype.nexus.repository.http.HttpResponses.ok;

@Named
@Singleton
public class AltlinuxHostedHandlers
{
  private static final Pattern RPM_PATH =
      Pattern.compile("^/?([^/]+)/RPMS\\.([^/]+)/([^/]+\\.rpm)$");

  private static final Pattern ARCH_REBUILD_PATH =
      Pattern.compile("^/?([^/]+)/base/rebuild$");

  private final AltlinuxIndexScheduler scheduler;

  public final Handler post;

  @Inject
  public AltlinuxHostedHandlers(final AltlinuxIndexScheduler scheduler) {
    this.scheduler = scheduler;
    this.post = (Context context) -> {
      String path = rawPath(context);

      if ("_rebuild".equals(path) || "/_rebuild".equals(path)) {
        List<String> rebuilt = this.scheduler.rebuildDirtyNow(context.getRepository());
        return textOk("rebuilt: " + String.join(", ", rebuilt) + "\n");
      }

      Matcher m = ARCH_REBUILD_PATH.matcher(path);
      if (m.matches()) {
        String arch = m.group(1);
        String component = context.getRequest().getParameters().get("component");
        if (component == null || component.isBlank()) {
          Object configured = context.getRepository().getConfiguration()
              .attributes("altlinux")
              .get("defaultComponent");
          component = (configured instanceof String && !((String) configured).isBlank())
              ? (String) configured
              : "classic";
        }
        this.scheduler.rebuildNow(context.getRepository(), arch, component);
        return textOk("rebuilt: " + arch + "/" + component + "\n");
      }

      return notFound("Expected POST /_rebuild or POST /{arch}/base/rebuild");
    };
  }

  public final Handler get = (Context context) -> {
    String path = rawPath(context);
    if ("RPM-GPG-KEY".equals(path) || "/RPM-GPG-KEY".equals(path)
        || "RPM-GPG-KEY.gpg".equals(path) || "/RPM-GPG-KEY.gpg".equals(path)) {
      Object rawKey = context.getRepository().getConfiguration()
          .attributes("altlinux")
          .get("gpgKeypair");
      if (!(rawKey instanceof String) || ((String) rawKey).isBlank()) {
        return notFound("GPG signing key is not configured for this repository");
      }
      byte[] binaryPub = AltlinuxReleaseSigner.exportPublicKeyBinary((String) rawKey);
      return ok(new BytesPayload(binaryPub, "application/pgp-keys"));
    }

    AltlinuxContentFacet facet = context.getRepository().facet(AltlinuxContentFacet.class);
    return facet.get(path)
        .<Response>map(HttpResponses::ok)
        .orElseGet(HttpResponses::notFound);
  };

  public final Handler put = (Context context) -> {
    String path = rawPath(context);
    Matcher m = RPM_PATH.matcher(path);
    if (!m.matches()) {
      return notFound("Expected /{arch}/RPMS.{component}/{file}.rpm");
    }
    String rebuildParam = context.getRequest().getParameters().get("rebuild");
    boolean scheduleDebounce = !"false".equalsIgnoreCase(rebuildParam);

    AltlinuxContentFacet facet = context.getRepository().facet(AltlinuxContentFacet.class);
    Content stored = facet.putRpm(
        m.group(1),
        m.group(2),
        m.group(3),
        context.getRequest().getPayload(),
        scheduleDebounce);
    return ok(stored);
  };

  public final Handler delete = (Context context) -> {
    String path = rawPath(context);
    Matcher m = RPM_PATH.matcher(path);
    if (!m.matches()) {
      return notFound("Expected DELETE /{arch}/RPMS.{component}/{file}.rpm");
    }
    String rebuildParam = context.getRequest().getParameters().get("rebuild");
    boolean scheduleDebounce = !"false".equalsIgnoreCase(rebuildParam);

    AltlinuxContentFacet facet = context.getRepository().facet(AltlinuxContentFacet.class);
    boolean deleted = facet.deleteRpm(
        m.group(1),
        m.group(2),
        m.group(3),
        scheduleDebounce);
    return deleted
        ? noContent()
        : notFound("Package not found: " + path);
  };

  private static Response textOk(final String body) {
    return ok(new BytesPayload(body.getBytes(StandardCharsets.UTF_8), "text/plain; charset=utf-8"));
  }

  private static String rawPath(final Context context) {
    TokenMatcher.State state = context.getAttributes().require(TokenMatcher.State.class);
    return state.getTokens().get("path");
  }
}
