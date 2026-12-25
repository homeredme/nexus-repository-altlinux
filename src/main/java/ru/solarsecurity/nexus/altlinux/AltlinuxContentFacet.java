package ru.example.nexus.altlinux;

import java.io.IOException;
import java.util.Optional;

import org.sonatype.nexus.repository.Facet;
import org.sonatype.nexus.repository.view.Content;
import org.sonatype.nexus.repository.view.Payload;

@Facet.Exposed
public interface AltlinuxContentFacet
    extends Facet
{
  Optional<Content> get(String path) throws IOException;

  Content putRpm(
      String arch,
      String component,
      String fileName,
      Payload payload,
      boolean scheduleDebounce) throws IOException;

  boolean deleteRpm(
      String arch,
      String component,
      String fileName,
      boolean scheduleDebounce) throws IOException;

  void rebuildIndex(String arch, String component) throws IOException;
}
