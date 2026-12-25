package ru.example.nexus.altlinux;

import javax.inject.Named;
import javax.inject.Singleton;

import org.sonatype.nexus.repository.browse.AssetPathBrowseNodeGenerator;

@Named(AltlinuxFormat.NAME)
@Singleton
public class AltlinuxBrowseNodeGenerator
    extends AssetPathBrowseNodeGenerator
{
}
