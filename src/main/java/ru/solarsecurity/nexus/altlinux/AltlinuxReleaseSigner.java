package ru.example.nexus.altlinux;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;

import org.bouncycastle.bcpg.ArmoredOutputStream;
import org.bouncycastle.bcpg.HashAlgorithmTags;
import org.bouncycastle.openpgp.PGPException;
import org.bouncycastle.openpgp.PGPPrivateKey;
import org.bouncycastle.openpgp.PGPPublicKey;
import org.bouncycastle.openpgp.PGPSecretKey;
import org.bouncycastle.openpgp.PGPSecretKeyRing;
import org.bouncycastle.openpgp.PGPSecretKeyRingCollection;
import org.bouncycastle.openpgp.PGPSignature;
import org.bouncycastle.openpgp.PGPSignatureGenerator;
import org.bouncycastle.openpgp.PGPUtil;
import org.bouncycastle.openpgp.operator.jcajce.JcaKeyFingerprintCalculator;
import org.bouncycastle.openpgp.operator.jcajce.JcaPGPContentSignerBuilder;
import org.bouncycastle.openpgp.operator.jcajce.JcePBESecretKeyDecryptorBuilder;

public final class AltlinuxReleaseSigner
{
  private AltlinuxReleaseSigner() {}

  public static byte[] clearsign(
      final byte[] releaseBytes,
      final String configuredKey,
      final String passphrase) throws IOException
  {
    if (configuredKey == null || configuredKey.isBlank()) {
      return releaseBytes;
    }

    try {
      PGPSecretKey secretKey = findSigningKey(decodeKeyBytes(configuredKey.trim()));
      char[] pass = (passphrase == null) ? new char[0] : passphrase.toCharArray();
      PGPPrivateKey privateKey = secretKey.extractPrivateKey(
          new JcePBESecretKeyDecryptorBuilder().build(pass));

      PGPSignatureGenerator signer = new PGPSignatureGenerator(
          new JcaPGPContentSignerBuilder(
              secretKey.getPublicKey().getAlgorithm(),
              HashAlgorithmTags.SHA256));
      signer.init(PGPSignature.CANONICAL_TEXT_DOCUMENT, privateKey);

      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try (ArmoredOutputStream armor = new ArmoredOutputStream(out)) {
        armor.beginClearText(HashAlgorithmTags.SHA256);

        String[] lines = new String(releaseBytes, StandardCharsets.UTF_8).split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
          String line = lines[i];
          if (i == lines.length - 1 && line.isEmpty()) {
            break;
          }
          byte[] canonical = (line + "\r\n").getBytes(StandardCharsets.UTF_8);
          signer.update(canonical);
          armor.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        }

        armor.endClearText();
        signer.generate().encode(armor);
      }
      return out.toByteArray();
    }
    catch (PGPException e) {
      throw new IOException("Failed to sign ALT Linux release file with GPG key", e);
    }
  }

  public static byte[] exportPublicKeyBinary(final String configuredKey) throws IOException {
    if (configuredKey == null || configuredKey.isBlank()) {
      return new byte[0];
    }

    try (InputStream in = PGPUtil.getDecoderStream(
             new ByteArrayInputStream(decodeKeyBytes(configuredKey.trim())));
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      PGPSecretKeyRingCollection rings =
          new PGPSecretKeyRingCollection(in, new JcaKeyFingerprintCalculator());
      Iterator<PGPSecretKeyRing> ringIt = rings.getKeyRings();
      boolean exported = false;

      while (ringIt.hasNext()) {
        PGPSecretKeyRing secretRing = ringIt.next();
        Iterator<PGPPublicKey> pubIt = secretRing.getPublicKeys();
        while (pubIt.hasNext()) {
          pubIt.next().encode(out);
          exported = true;
        }
      }

      if (!exported) {
        throw new IOException("No public key packets found in attributes.altlinux.gpgKeypair");
      }
      return out.toByteArray();
    }
    catch (PGPException e) {
      throw new IOException("Failed to export binary OpenPGP public key", e);
    }
  }

  private static byte[] decodeKeyBytes(final String raw) {
    if (raw.startsWith("base64:")) {
      return Base64.getDecoder().decode(raw.substring("base64:".length()));
    }
    return raw.getBytes(StandardCharsets.UTF_8);
  }

  private static PGPSecretKey findSigningKey(final byte[] keyBytes)
      throws IOException, PGPException
  {
    try (InputStream in = PGPUtil.getDecoderStream(new ByteArrayInputStream(keyBytes))) {
      PGPSecretKeyRingCollection rings =
          new PGPSecretKeyRingCollection(in, new JcaKeyFingerprintCalculator());
      Iterator<PGPSecretKeyRing> ringIt = rings.getKeyRings();
      while (ringIt.hasNext()) {
        Iterator<PGPSecretKey> keyIt = ringIt.next().getSecretKeys();
        while (keyIt.hasNext()) {
          PGPSecretKey key = keyIt.next();
          if (key.isSigningKey() && !key.isPrivateKeyEmpty()) {
            return key;
          }
        }
      }
    }
    throw new IOException("No usable signing secret key found in attributes.altlinux.gpgKeypair");
  }
}
