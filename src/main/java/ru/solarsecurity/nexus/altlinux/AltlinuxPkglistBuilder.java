package ru.example.nexus.altlinux;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;

public final class AltlinuxPkglistBuilder
{
  private static final int RPM_LEAD_BYTES = 96;
  private static final int HEADER_INTRO_BYTES = 16;
  private static final int INDEX_ENTRY_BYTES = 16;

  private static final int RPM_STRING_TYPE = 6;

  private static final int RPMTAG_ARCH = 1022;
  private static final int RPMTAG_SOURCEPACKAGE = 1106;

  private static final int CRPMTAG_FILENAME = 1000000;
  private static final int CRPMTAG_FILESIZE = 1000001;
  private static final int CRPMTAG_MD5 = 1000005;
  private static final int CRPMTAG_DIRECTORY = 1000010;
  private static final int CRPMTAG_UPDATE_SUMMARY = 1000020;

  private AltlinuxPkglistBuilder() {}

  public static final class RpmInput
  {
    private final String fileName;
    private final byte[] rpmBytes;

    public RpmInput(final String fileName, final byte[] rpmBytes) {
      this.fileName = fileName;
      this.rpmBytes = rpmBytes;
    }

    public String fileName() {
      return fileName;
    }

    public byte[] rpmBytes() {
      return rpmBytes;
    }
  }

  private static final class IndexEntry
  {
    final int tag;
    final int type;
    final int count;
    final byte[] rawData;

    IndexEntry(final int tag, final int type, final int count, final byte[] rawData) {
      this.tag = tag;
      this.type = type;
      this.count = count;
      this.rawData = rawData;
    }

    int tag() {
      return tag;
    }

    int type() {
      return type;
    }

    int count() {
      return count;
    }

    byte[] rawData() {
      return rawData;
    }
  }

  public static Map<String, byte[]> buildBaseMetadata(
      final String arch,
      final String component,
      final String suite,
      final List<RpmInput> rpms) throws IOException
  {
    String cleanSuite = (suite == null || suite.isBlank()) ? "custom" : suite.trim();
    byte[] pkglist = buildPkglist(arch, component, rpms);
    byte[] pkglistBz2 = compressBzip2(pkglist);

    String componentReleaseText =
        "Archive: " + cleanSuite + "\n"
            + "Component: " + component + "\n"
            + "Origin: Nexus\n"
            + "Label: Nexus ALT Linux Repository\n"
            + "Architecture: " + arch + "\n";
    byte[] componentRelease = componentReleaseText.getBytes(StandardCharsets.UTF_8);

    String pkglistName = "pkglist." + component;
    String pkglistBz2Name = "pkglist." + component + ".bz2";
    String compReleaseName = "release." + component;

    StringBuilder release = new StringBuilder();
    release.append("Origin: Nexus\n");
    release.append("Label: Nexus ALT Linux Repository\n");
    release.append("Suite: ").append(cleanSuite).append('\n');
    release.append("Codename: ").append(cleanSuite).append('\n');
    release.append("Architectures: ").append(arch).append('\n');
    release.append("Components: ").append(component).append('\n');
    release.append("Description: ALT Linux apt-rpm repository\n");

    String relPkglist = "base/" + pkglistName;
    String relPkglistBz2 = "base/" + pkglistBz2Name;
    String relCompRelease = "base/" + compReleaseName;

    appendDigestSection(release, "MD5Sum", "MD5",
        relPkglist, pkglist,
        relPkglistBz2, pkglistBz2,
        relCompRelease, componentRelease);
    appendDigestSection(release, "SHA256", "SHA-256",
        relPkglist, pkglist,
        relPkglistBz2, pkglistBz2,
        relCompRelease, componentRelease);
    appendBlake2bSection(release,
        relPkglist, pkglist,
        relPkglistBz2, pkglistBz2,
        relCompRelease, componentRelease);

    Map<String, byte[]> result = new LinkedHashMap<>();
    result.put(pkglistName, pkglist);
    result.put(pkglistBz2Name, pkglistBz2);
    result.put(compReleaseName, componentRelease);
    result.put("release", release.toString().getBytes(StandardCharsets.UTF_8));
    return result;
  }

  public static String detectArch(final byte[] rpm, final String fileName) {
    if (rpm != null && rpm.length >= RPM_LEAD_BYTES + HEADER_INTRO_BYTES) {
      try {
        int sigStart = RPM_LEAD_BYTES;
        validateHeaderMagic(rpm, sigStart, "signature header");
        int sigNindex = readIntBE(rpm, sigStart + 8);
        int sigHsize = readIntBE(rpm, sigStart + 12);
        int sigStoreEnd =
            sigStart + HEADER_INTRO_BYTES + (sigNindex * INDEX_ENTRY_BYTES) + sigHsize;
        int hdrStart = (sigStoreEnd + 7) & ~7;

        validateHeaderMagic(rpm, hdrStart, "main header");
        int nindex = readIntBE(rpm, hdrStart + 8);
        int hsize = readIntBE(rpm, hdrStart + 12);
        int indexBase = hdrStart + HEADER_INTRO_BYTES;
        int storeBase = indexBase + (nindex * INDEX_ENTRY_BYTES);

        if (storeBase + hsize <= rpm.length) {
          String arch = null;
          boolean isSource = false;
          for (int i = 0; i < nindex; i++) {
            int pos = indexBase + (i * INDEX_ENTRY_BYTES);
            int tag = readIntBE(rpm, pos);
            int type = readIntBE(rpm, pos + 4);
            int offset = readIntBE(rpm, pos + 8);
            if (tag == RPMTAG_SOURCEPACKAGE) {
              isSource = true;
            }
            else if (tag == RPMTAG_ARCH && type == RPM_STRING_TYPE) {
              arch = readCString(rpm, storeBase + offset, storeBase + hsize);
            }
          }
          if (isSource) {
            return "SRPMS";
          }
          if (arch != null && !arch.isBlank()) {
            return arch.trim();
          }
        }
      }
      catch (IOException ignored) {
        // Откат на разбор имени файла ниже
      }
    }

    if (fileName != null && fileName.endsWith(".rpm")) {
      String withoutExt = fileName.substring(0, fileName.length() - 4);
      int lastDot = withoutExt.lastIndexOf('.');
      if (lastDot > 0 && lastDot < withoutExt.length() - 1) {
        String candidate = withoutExt.substring(lastDot + 1).trim();
        if (!candidate.isEmpty()) {
          return "src".equals(candidate) ? "SRPMS" : candidate;
        }
      }
    }
    return "x86_64";
  }

  private static byte[] buildPkglist(
      final String arch,
      final String component,
      final List<RpmInput> rpms) throws IOException
  {
    List<RpmInput> sorted = new ArrayList<>(rpms);
    sorted.sort(Comparator.comparing(RpmInput::fileName));

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (RpmInput item : sorted) {
      out.write(buildAptRpmHeader(arch, component, item.fileName(), item.rpmBytes()));
    }
    return out.toByteArray();
  }

  private static byte[] buildAptRpmHeader(
      final String arch,
      final String component,
      final String fileName,
      final byte[] rpm) throws IOException
  {
    if (rpm.length < RPM_LEAD_BYTES + HEADER_INTRO_BYTES) {
      throw new IOException("RPM too short: " + fileName);
    }

    int sigStart = RPM_LEAD_BYTES;
    validateHeaderMagic(rpm, sigStart, "signature header");
    int sigNindex = readIntBE(rpm, sigStart + 8);
    int sigHsize = readIntBE(rpm, sigStart + 12);
    int sigStoreEnd =
        sigStart + HEADER_INTRO_BYTES + (sigNindex * INDEX_ENTRY_BYTES) + sigHsize;
    int hdrStart = (sigStoreEnd + 7) & ~7;

    validateHeaderMagic(rpm, hdrStart, "main header");
    int nindex = readIntBE(rpm, hdrStart + 8);
    int hsize = readIntBE(rpm, hdrStart + 12);
    int indexBase = hdrStart + HEADER_INTRO_BYTES;
    int storeBase = indexBase + (nindex * INDEX_ENTRY_BYTES);
    int storeEnd = storeBase + hsize;
    if (storeEnd > rpm.length) {
      throw new IOException("Corrupt RPM header store: " + fileName);
    }

    int[] tags = new int[nindex];
    int[] types = new int[nindex];
    int[] offsets = new int[nindex];
    int[] counts = new int[nindex];
    List<Integer> sortedOffsets = new ArrayList<>(nindex + 1);
    for (int i = 0; i < nindex; i++) {
      int pos = indexBase + (i * INDEX_ENTRY_BYTES);
      tags[i] = readIntBE(rpm, pos);
      types[i] = readIntBE(rpm, pos + 4);
      offsets[i] = readIntBE(rpm, pos + 8);
      counts[i] = readIntBE(rpm, pos + 12);
      if (!sortedOffsets.contains(offsets[i])) {
        sortedOffsets.add(offsets[i]);
      }
    }
    sortedOffsets.add(hsize);
    sortedOffsets.sort(Integer::compareTo);

    List<IndexEntry> entries = new ArrayList<>(nindex + 5);
    for (int i = 0; i < nindex; i++) {
      int tag = tags[i];
      if (tag < 100 || tag >= CRPMTAG_FILENAME) {
        continue;
      }
      int startOff = offsets[i];
      int endOff = hsize;
      for (int off : sortedOffsets) {
        if (off > startOff) {
          endOff = off;
          break;
        }
      }
      int len = Math.max(0, Math.min(endOff, hsize) - startOff);
      byte[] raw = new byte[len];
      System.arraycopy(rpm, storeBase + startOff, raw, 0, len);
      entries.add(new IndexEntry(tag, types[i], counts[i], raw));
    }

    entries.add(new IndexEntry(CRPMTAG_FILENAME, RPM_STRING_TYPE, 1, cString(fileName)));
    entries.add(new IndexEntry(CRPMTAG_FILESIZE, 4, 1, int32BE(rpm.length)));
    entries.add(new IndexEntry(CRPMTAG_MD5, RPM_STRING_TYPE, 1, cString(digestHex("MD5", rpm))));
    entries.add(new IndexEntry(
        CRPMTAG_DIRECTORY, RPM_STRING_TYPE, 1, cString("RPMS." + component)));
    entries.add(new IndexEntry(CRPMTAG_UPDATE_SUMMARY, RPM_STRING_TYPE, 1, cString("")));

    entries.sort(Comparator.comparingInt(IndexEntry::tag));

    ByteArrayOutputStream indexBuf = new ByteArrayOutputStream();
    DataOutputStream indexOut = new DataOutputStream(indexBuf);
    ByteArrayOutputStream storeBuf = new ByteArrayOutputStream();

    for (IndexEntry entry : entries) {
      int align = alignmentFor(entry.type());
      int current = storeBuf.size();
      int pad = (align - (current % align)) % align;
      for (int p = 0; p < pad; p++) {
        storeBuf.write(0);
      }
      int offset = storeBuf.size();
      storeBuf.write(entry.rawData());
      indexOut.writeInt(entry.tag());
      indexOut.writeInt(entry.type());
      indexOut.writeInt(offset);
      indexOut.writeInt(entry.count());
    }
    ByteArrayOutputStream header = new ByteArrayOutputStream();
    DataOutputStream headerOut = new DataOutputStream(header);
    headerOut.write(new byte[] { (byte) 0x8e, (byte) 0xad, (byte) 0xe8, 0x01 });
    headerOut.writeInt(0);
    headerOut.writeInt(entries.size());
    headerOut.writeInt(storeBuf.size());
    headerOut.write(indexBuf.toByteArray());
    headerOut.write(storeBuf.toByteArray());
    return header.toByteArray();
  }

  private static void appendDigestSection(
  final StringBuilder out,
  final String header,
  final String algorithm,
  final String name1, final byte[] data1,
  final String name2, final byte[] data2,
  final String name3, final byte[] data3)
  {
    out.append(header).append(":\n");
    appendDigestLine(out, algorithm, name1, data1);
    appendDigestLine(out, algorithm, name2, data2);
    appendDigestLine(out, algorithm, name3, data3);
  }

  private static void appendDigestLine(
    final StringBuilder out,
    final String algorithm,
    final String name,
    final byte[] data)
    {
      out.append(' ')
      .append(digestHex(algorithm, data))
      .append(' ')
      .append(data.length)
      .append(' ')
      .append(name)
      .append('\n');
    }

    private static void appendBlake2bSection(
      final StringBuilder out,
      final String name1, final byte[] data1,
      final String name2, final byte[] data2,
      final String name3, final byte[] data3)
  {
    out.append("BLAKE2b:\n");
    appendBlake2bLine(out, name1, data1);
    appendBlake2bLine(out, name2, data2);
    appendBlake2bLine(out, name3, data3);
  }

  private static void appendBlake2bLine(
      final StringBuilder out,
      final String name,
      final byte[] data)
  {
    out.append(' ')
        .append(blake2b512Hex(data))
        .append(' ')
        .append(data.length)
        .append(' ')
        .append(name)
        .append('\n');
  }

   private static final long[] BLAKE2B_IV = {
      0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL,
      0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1L,
      0x510e527fade682d1L, 0x9b05688c2b3e6c1fL,
      0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L
  };

  private static final byte[][] BLAKE2B_SIGMA = {
      {  0,  1,  2,  3,  4,  5,  6,  7,  8,  9, 10, 11, 12, 13, 14, 15 },
      { 14, 10,  4,  8,  9, 15, 13,  6,  1, 12,  0,  2, 11,  7,  5,  3 },
      { 11,  8, 12,  0,  5,  2, 15, 13, 10, 14,  3,  6,  7,  1,  9,  4 },
      {  7,  9,  3,  1, 13, 12, 11, 14,  2,  6,  5, 10,  4,  0, 15,  8 },
      {  9,  0,  5,  7,  2,  4, 10, 15, 14,  1, 11, 12,  6,  8,  3, 13 },
      {  2, 12,  6, 10,  0, 11,  8,  3,  4, 13,  7,  5, 15, 14,  1,  9 },
      { 12,  5,  1, 15, 14, 13,  4, 10,  0,  7,  6,  3,  9,  2,  8, 11 },
      { 13, 11,  7, 14, 12,  1,  3,  9,  5,  0, 15,  4,  8,  6,  2, 10 },
      {  6, 15, 14,  9, 11,  3,  0,  8, 12,  2, 13,  7,  1,  4, 10,  5 },
      { 10,  2,  8,  4,  7,  6,  1,  5, 15, 11,  9, 14,  3, 12, 13,  0 },
      {  0,  1,  2,  3,  4,  5,  6,  7,  8,  9, 10, 11, 12, 13, 14, 15 },
      { 14, 10,  4,  8,  9, 15, 13,  6,  1, 12,  0,  2, 11,  7,  5,  3 }
  };

  private static String blake2b512Hex(final byte[] bytes) {
    long[] h = BLAKE2B_IV.clone();
    h[0] ^= 0x01010040L;
    long[] m = new long[16];
    int offset = 0;
    long t0 = 0L;
    long t1 = 0L;

    while (bytes.length - offset > 128) {
      long prev = t0;
      t0 += 128L;
      if (Long.compareUnsigned(t0, prev) < 0) {
        t1++;
      }
      loadBlockLE(bytes, offset, m);
      blake2bCompress(h, m, t0, t1, false);
      offset += 128;
    }

    byte[] last = new byte[128];
    int rem = bytes.length - offset;
    System.arraycopy(bytes, offset, last, 0, rem);
    long prev = t0;
    t0 += rem;
    if (Long.compareUnsigned(t0, prev) < 0) {
      t1++;
    }
    loadBlockLE(last, 0, m);
    blake2bCompress(h, m, t0, t1, true);

    byte[] out = new byte[64];
    for (int i = 0; i < 8; i++) {
      long v = h[i];
      for (int j = 0; j < 8; j++) {
        out[i * 8 + j] = (byte) (v >>> (j * 8));
      }
    }
    return toHex(out);
  }

  private static void loadBlockLE(final byte[] buf, final int off, final long[] m) {
    for (int i = 0; i < 16; i++) {
      int p = off + i * 8;
      m[i] = (buf[p] & 0xFFL)
          | ((buf[p + 1] & 0xFFL) << 8)
          | ((buf[p + 2] & 0xFFL) << 16)
          | ((buf[p + 3] & 0xFFL) << 24)
          | ((buf[p + 4] & 0xFFL) << 32)
          | ((buf[p + 5] & 0xFFL) << 40)
          | ((buf[p + 6] & 0xFFL) << 48)
          | ((buf[p + 7] & 0xFFL) << 56);
    }
  }

  private static void blake2bCompress(
      final long[] h,
      final long[] m,
      final long t0,
      final long t1,
      final boolean last)
  {
    long[] v = new long[16];
    System.arraycopy(h, 0, v, 0, 8);
    System.arraycopy(BLAKE2B_IV, 0, v, 8, 8);
    v[12] ^= t0;
    v[13] ^= t1;
    if (last) {
      v[14] = ~v[14];
    }

    for (int r = 0; r < 12; r++) {
      byte[] s = BLAKE2B_SIGMA[r];
      mixG(v, 0, 4,  8, 12, m[s[0]],  m[s[1]]);
      mixG(v, 1, 5,  9, 13, m[s[2]],  m[s[3]]);
      mixG(v, 2, 6, 10, 14, m[s[4]],  m[s[5]]);
      mixG(v, 3, 7, 11, 15, m[s[6]],  m[s[7]]);
      mixG(v, 0, 5, 10, 15, m[s[8]],  m[s[9]]);
      mixG(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
      mixG(v, 2, 7,  8, 13, m[s[12]], m[s[13]]);
      mixG(v, 3, 4,  9, 14, m[s[14]], m[s[15]]);
    }

    for (int i = 0; i < 8; i++) {
      h[i] ^= v[i] ^ v[i + 8];
    }
  }

  private static void mixG(
      final long[] v,
      final int a, final int b, final int c, final int d,
      final long x, final long y)
  {
    v[a] = v[a] + v[b] + x;
    v[d] = Long.rotateRight(v[d] ^ v[a], 32);
    v[c] = v[c] + v[d];
    v[b] = Long.rotateRight(v[b] ^ v[c], 24);
    v[a] = v[a] + v[b] + y;
    v[d] = Long.rotateRight(v[d] ^ v[a], 16);
    v[c] = v[c] + v[d];
    v[b] = Long.rotateRight(v[b] ^ v[c], 63);
  }

  private static byte[] compressBzip2(final byte[] input) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (BZip2CompressorOutputStream bz2 = new BZip2CompressorOutputStream(out)) {
      bz2.write(input);
    }
    return out.toByteArray();
    }

  private static void validateHeaderMagic(
    final byte[] buf,
    final int offset,
    final String label) throws IOException
    {
    if (offset + 4 > buf.length
      || (buf[offset] & 0xFF) != 0x8E
      || (buf[offset + 1] & 0xFF) != 0xAD
      || (buf[offset + 2] & 0xFF) != 0xE8
      || (buf[offset + 3] & 0xFF) != 0x01) {
        throw new IOException("Invalid RPM magic for " + label);
    }
    }

  private static int readIntBE(final byte[] buf, final int offset) {
    return ((buf[offset] & 0xFF) << 24)
    | ((buf[offset + 1] & 0xFF) << 16)
    | ((buf[offset + 2] & 0xFF) << 8)
    | (buf[offset + 3] & 0xFF);
  }

  private static byte[] int32BE(final int value) {
    return new byte[] {
      (byte) ((value >>> 24) & 0xFF),
      (byte) ((value >>> 16) & 0xFF),
      (byte) ((value >>> 8) & 0xFF),
      (byte) (value & 0xFF)
    };
  }

  private static byte[] cString(final String value) {
    byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
    byte[] terminated = new byte[utf8.length + 1];
    System.arraycopy(utf8, 0, terminated, 0, utf8.length);
    return terminated;
  }

  private static String readCString(final byte[] buf, final int start, final int limit) {
    int end = start;
    while (end < limit && buf[end] != 0) {
      end++;
    }
    return new String(buf, start, end - start, StandardCharsets.UTF_8);
  }

  private static int alignmentFor(final int rpmType) {
    switch (rpmType) {
      case 3:
      return 2;
      case 4:
      return 4;
      case 5:
      return 8;
      default:
      return 1;
    }
  }

  private static String digestHex(final String algorithm, final byte[] bytes) {
    try {
      byte[] digest = MessageDigest.getInstance(algorithm).digest(bytes);
      StringBuilder hex = new StringBuilder(digest.length * 2);
      for (byte b : digest) {
        hex.append(Character.forDigit((b >> 4) & 0xF, 16));
        hex.append(Character.forDigit(b & 0xF, 16));
      }
      return hex.toString();
    }
    catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(algorithm + " unavailable", e);
    }
  }

  private static String toHex(final byte[] digest) {
    StringBuilder hex = new StringBuilder(digest.length * 2);
    for (byte b : digest) {
      hex.append(Character.forDigit((b >> 4) & 0xF, 16));
      hex.append(Character.forDigit(b & 0xF, 16));
    }
    return hex.toString();
  }
}