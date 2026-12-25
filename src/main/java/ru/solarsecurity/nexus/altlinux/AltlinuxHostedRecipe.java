package ru.example.nexus.altlinux;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Provider;
import javax.inject.Singleton;

import org.sonatype.nexus.repository.Format;
import org.sonatype.nexus.repository.RecipeSupport;
import org.sonatype.nexus.repository.Repository;
import org.sonatype.nexus.repository.Type;
import org.sonatype.nexus.repository.attributes.AttributesFacet;
import org.sonatype.nexus.repository.http.HttpHandlers;
import org.sonatype.nexus.repository.http.HttpMethods;
import org.sonatype.nexus.repository.storage.ComponentMaintenance;
import org.sonatype.nexus.repository.storage.StorageFacet;
import org.sonatype.nexus.repository.types.HostedType;
import org.sonatype.nexus.repository.view.ConfigurableViewFacet;
import org.sonatype.nexus.repository.view.Route;
import org.sonatype.nexus.repository.view.Router;
import org.sonatype.nexus.repository.view.ViewFacet;
import org.sonatype.nexus.repository.view.handlers.TimingHandler;
import org.sonatype.nexus.repository.view.matchers.ActionMatcher;
import org.sonatype.nexus.repository.view.matchers.logic.LogicMatchers;
import org.sonatype.nexus.repository.view.matchers.token.TokenMatcher;
import org.sonatype.nexus.repository.search.ElasticSearchFacet;

@Named(AltlinuxHostedRecipe.NAME)
@Singleton
public class AltlinuxHostedRecipe
    extends RecipeSupport
{
  public static final String NAME = "altlinux-hosted";

  @Inject
  private Provider<AttributesFacet> attributesFacet;

  @Inject
  private Provider<StorageFacet> storageFacet;

  @Inject
  @Named(AltlinuxFormat.NAME)
  private Provider<ComponentMaintenance> componentMaintenance;

  @Inject
  private Provider<ElasticSearchFacet> searchFacet;

  @Inject
  private Provider<ConfigurableViewFacet> viewFacet;

  @Inject
  private Provider<AltlinuxContentFacetImpl> contentFacet;

  @Inject
  private TimingHandler timingHandler;

  @Inject
  private AltlinuxHostedHandlers handlers;

  @Inject
  public AltlinuxHostedRecipe(
      @Named(HostedType.NAME) final Type type,
      @Named(AltlinuxFormat.NAME) final Format format)
  {
    super(type, format);
  }

  @Override
  public void apply(final Repository repository) throws Exception {
    repository.attach(attributesFacet.get());
    repository.attach(storageFacet.get());
    repository.attach(componentMaintenance.get());
    repository.attach(searchFacet.get());
    repository.attach(contentFacet.get());
    repository.attach(configure(viewFacet.get()));
  }

  private ViewFacet configure(final ConfigurableViewFacet facet) {
    Router.Builder builder = new Router.Builder();

    builder.route(new Route.Builder()
        .matcher(LogicMatchers.and(
            new ActionMatcher(HttpMethods.GET, HttpMethods.HEAD),
            new TokenMatcher("/{path:.+}")))
        .handler(timingHandler)
        .handler(handlers.get)
        .create());

    builder.route(new Route.Builder()
        .matcher(LogicMatchers.and(
            new ActionMatcher(HttpMethods.PUT),
            new TokenMatcher("/{path:.+}")))
        .handler(timingHandler)
        .handler(handlers.put)
        .create());

    builder.route(new Route.Builder()
        .matcher(LogicMatchers.and(
            new ActionMatcher(HttpMethods.POST),
            new TokenMatcher("/{path:.+}")))
        .handler(timingHandler)
        .handler(handlers.post)
        .create());

    builder.route(new Route.Builder()
        .matcher(LogicMatchers.and(
            new ActionMatcher(HttpMethods.DELETE),
            new TokenMatcher("/{path:.+}")))
        .handler(timingHandler)
        .handler(handlers.delete)
        .create());

    builder.defaultHandlers(HttpHandlers.notFound());
    facet.configure(builder.create());
    return facet;
  }
}
