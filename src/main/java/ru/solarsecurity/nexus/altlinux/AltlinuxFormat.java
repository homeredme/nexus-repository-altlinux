package ru.example.nexus.altlinux;

import javax.inject.Named;
import javax.inject.Singleton;

import org.sonatype.nexus.repository.Format;

@Named(AltlinuxFormat.NAME)
@Singleton
public class AltlinuxFormat
    extends Format
{
  public static final String NAME = "altlinux";

  public AltlinuxFormat() {
    super(NAME);
  }
}
