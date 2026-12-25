package com.legaldms.dmsbackend.crypto;

import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Streaming implementation of the Infoveri IVE1 envelope-encrypted file format.
 */
@Service
public class FileEncryptionService {

    private static final byte[] MAGIC = {'I', 'V', 'E', '1'};
    private static final int FORMAT_VERSION = 1;
    private static final String ALGORITHM = "AES-256-GCM";
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String WRAP_AAD_PREFIX = "IVE1-wrap|";
    private static final int CHUNK_SIZE = 1024 * 1024;
    private static final int GCM_TAG_BITS = 128;
    private static final int GCM_TAG_BYTES = GCM_TAG_BITS / 8;
    private static final int WRAP_NONCE_BYTES = 12;
    private static final int NONCE_PREFIX_BYTES = 8;
    private static final int DEK_BYTES = 32;
    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final KeyProvider keyProvider;
    private final SecureRandom secureRandom = new SecureRandom();

    public FileEncryptionService(KeyProvider keyProvider) {
        this.keyProvider = keyProvider;
    }

    /**
     * Encrypts the plaintext stream into the IVE1 format while computing the
     * SHA-256 and size of the plaintext. The input stream is read once.
     */
    public EncryptionResult encrypt(InputStream plaintext, String storagePath, OutputStream encryptedOut)
            throws IOException {
        Objects.requireNonNull(plaintext, "plaintext");
        Objects.requireNonNull(encryptedOut, "encryptedOut");
        if (storagePath == null || storagePath.isBlank()) {
            throw new IllegalArgumentException("Storage path must not be blank");
        }

        String keyId = keyProvider.getActiveKeyId();
        SecretKey kek = keyProvider.getKey(keyId);

        byte[] dek = new byte[DEK_BYTES];
        byte[] wrapNonce = new byte[WRAP_NONCE_BYTES];
        byte[] np = new byte[NONCE_PREFIX_BYTES];
        secureRandom.nextBytes(dek);
        secureRandom.nextBytes(wrapNonce);
        secureRandom.nextBytes(np);

        SecretKey dekKey = new SecretKeySpec(dek, "AES");
        try {
            byte[] wdek = wrapDek(kek, wrapNonce, dek, storagePath);
            byte[] headerBytes = buildHeader(keyId, wdek, np);
            if (headerBytes.length > MAX_HEADER_BYTES) {
                throw new FileEncryptionException("Encryption header is too large");
            }
            byte[] headerHash = sha256(headerBytes);

            encryptedOut.write(MAGIC);
            writeInt(encryptedOut, headerBytes.length);
            encryptedOut.write(headerBytes);

            PushbackInputStream input = new PushbackInputStream(plaintext, 1);
            MessageDigest digest = newSha256();
            byte[] buffer = new byte[CHUNK_SIZE];
            long totalBytes = 0;
            long chunkIndex = 0;

            while (true) {
                int read = readUpTo(input, buffer, CHUNK_SIZE);
                boolean last;
                if (read < CHUNK_SIZE) {
                    last = true;
                } else {
                    int next = input.read();
                    if (next == -1) {
                        last = true;
                    } else {
                        input.unread(next);
                        last = false;
                    }
                }

                digest.update(buffer, 0, read);
                totalBytes += read;
                encryptChunk(dekKey, np, headerHash, chunkIndex, last, buffer, read, encryptedOut);

                if (last) {
                    break;
                }
                chunkIndex++;
                if (chunkIndex > 0xFFFFFFFFL) {
                    throw new FileEncryptionException("File has too many chunks for IVE1");
                }
            }

            return new EncryptionResult(HexFormat.of().formatHex(digest.digest()), totalBytes);
        } catch (GeneralSecurityException ex) {
            throw new FileEncryptionException("Unable to encrypt file", ex);
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    /**
     * Verifies and decrypts an IVE1 stream. Each chunk's authentication tag is
     * verified before that chunk's plaintext is written to {@code plaintextOut}.
     */
    public DecryptionResult decrypt(InputStream encryptedIn, String storagePath, OutputStream plaintextOut)
            throws IOException {
        Objects.requireNonNull(encryptedIn, "encryptedIn");
        Objects.requireNonNull(plaintextOut, "plaintextOut");
        if (storagePath == null || storagePath.isBlank()) {
            throw new IllegalArgumentException("Storage path must not be blank");
        }

        byte[] magic = readExact(encryptedIn, MAGIC.length);
        if (magic == null) {
            throw new FileEncryptionException("Truncated IVE1 file");
        }
        if (!Arrays.equals(magic, MAGIC)) {
            throw new LegacyUnencryptedFileException("Legacy unencrypted file");
        }
        byte[] lengthBytes = readExact(encryptedIn, 4);
        if (lengthBytes == null) {
            throw new FileEncryptionException("Truncated IVE1 header");
        }
        int headerLength = readInt(lengthBytes, 0);
        if (headerLength <= 0 || headerLength > MAX_HEADER_BYTES) {
            throw new FileEncryptionException("Invalid IVE1 header length");
        }
        byte[] headerBytes = readExact(encryptedIn, headerLength);
        if (headerBytes == null) {
            throw new FileEncryptionException("Truncated IVE1 header");
        }

        Header header = parseHeader(headerBytes);
        byte[] np = decodeHeaderBytes(header.np, NONCE_PREFIX_BYTES, "nonce prefix");
        byte[] wdek = decodeHeaderBytes(header.wdek, WRAP_NONCE_BYTES + DEK_BYTES + GCM_TAG_BYTES, "wrapped key");
        byte[] headerHash = sha256(headerBytes);

        SecretKey kek = keyProvider.getKey(header.kid);
        byte[] dek = unwrapDek(kek, wdek, storagePath);
        SecretKey dekKey = new SecretKeySpec(dek, "AES");
        try {
            PushbackInputStream input = new PushbackInputStream(encryptedIn, 1);
            MessageDigest digest = newSha256();
            byte[] buffer = new byte[CHUNK_SIZE + GCM_TAG_BYTES];
            long totalBytes = 0;
            long chunkIndex = 0;

            while (true) {
                int read = readUpTo(input, buffer, CHUNK_SIZE + GCM_TAG_BYTES);
                if (read == 0) {
                    throw new FileEncryptionException("Truncated IVE1 file");
                }
                boolean last;
                if (read < CHUNK_SIZE + GCM_TAG_BYTES) {
                    last = true;
                } else {
                    int next = input.read();
                    if (next == -1) {
                        last = true;
                    } else {
                        input.unread(next);
                        last = false;
                    }
                }
                if (read < GCM_TAG_BYTES) {
                    throw new FileEncryptionException("Invalid encrypted chunk");
                }

                byte[] plaintext = decryptChunk(dekKey, np, headerHash, chunkIndex, last, buffer, read);
                try {
                    plaintextOut.write(plaintext);
                    digest.update(plaintext);
                    totalBytes += plaintext.length;
                } finally {
                    Arrays.fill(plaintext, (byte) 0);
                }

                if (last) {
                    break;
                }
                chunkIndex++;
                if (chunkIndex > 0xFFFFFFFFL) {
                    throw new FileEncryptionException("File has too many chunks for IVE1");
                }
            }
            return new DecryptionResult(HexFormat.of().formatHex(digest.digest()), totalBytes);
        } finally {
            Arrays.fill(dek, (byte) 0);
        }
    }

    private byte[] wrapDek(SecretKey kek, byte[] wrapNonce, byte[] dek, String storagePath)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, kek, new GCMParameterSpec(GCM_TAG_BITS, wrapNonce));
        cipher.updateAAD((WRAP_AAD_PREFIX + storagePath).getBytes(StandardCharsets.UTF_8));
        byte[] wrapped = cipher.doFinal(dek);
        byte[] wdek = new byte[WRAP_NONCE_BYTES + wrapped.length];
        System.arraycopy(wrapNonce, 0, wdek, 0, WRAP_NONCE_BYTES);
        System.arraycopy(wrapped, 0, wdek, WRAP_NONCE_BYTES, wrapped.length);
        return wdek;
    }

    private byte[] unwrapDek(SecretKey kek, byte[] wdek, String storagePath) {
        byte[] nonce = Arrays.copyOfRange(wdek, 0, WRAP_NONCE_BYTES);
        byte[] wrapped = Arrays.copyOfRange(wdek, WRAP_NONCE_BYTES, wdek.length);
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, kek, new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD((WRAP_AAD_PREFIX + storagePath).getBytes(StandardCharsets.UTF_8));
            byte[] dek = cipher.doFinal(wrapped);
            if (dek.length != DEK_BYTES) {
                Arrays.fill(dek, (byte) 0);
                throw new FileEncryptionException("Invalid wrapped data key");
            }
            return dek;
        } catch (GeneralSecurityException ex) {
            throw new FileEncryptionException("Unable to decrypt file key", ex);
        }
    }

    private void encryptChunk(SecretKey dekKey, byte[] np, byte[] headerHash, long chunkIndex,
                              boolean last, byte[] plaintext, int length, OutputStream out)
            throws GeneralSecurityException, IOException {
        byte[] nonce = chunkNonce(np, chunkIndex);
        byte[] aad = chunkAad(headerHash, chunkIndex, last);
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, dekKey, new GCMParameterSpec(GCM_TAG_BITS, nonce));
        cipher.updateAAD(aad);
        byte[] ciphertext = cipher.doFinal(plaintext, 0, length);
        out.write(ciphertext);
        Arrays.fill(ciphertext, (byte) 0);
    }

    private byte[] decryptChunk(SecretKey dekKey, byte[] np, byte[] headerHash, long chunkIndex,
                                boolean last, byte[] ciphertext, int length) {
        byte[] nonce = chunkNonce(np, chunkIndex);
        byte[] aad = chunkAad(headerHash, chunkIndex, last);
        try {
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, dekKey, new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(ciphertext, 0, length);
        } catch (GeneralSecurityException ex) {
            throw new FileEncryptionException("Unable to authenticate encrypted file", ex);
        }
    }

    private byte[] buildHeader(String keyId, byte[] wdek, byte[] np) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("v", FORMAT_VERSION);
        json.put("alg", ALGORITHM);
        json.put("kid", keyId);
        json.put("wdek", Base64.getEncoder().encodeToString(wdek));
        json.put("np", Base64.getEncoder().encodeToString(np));
        json.put("cs", CHUNK_SIZE);
        try {
            return OBJECT_MAPPER.writeValueAsBytes(json);
        } catch (Exception ex) {
            throw new FileEncryptionException("Unable to serialize encryption header", ex);
        }
    }

    private Header parseHeader(byte[] headerBytes) {
        Header header;
        try {
            header = OBJECT_MAPPER.readValue(headerBytes, Header.class);
        } catch (Exception ex) {
            throw new FileEncryptionException("Malformed IVE1 header", ex);
        }
        if (header == null
                || header.v != FORMAT_VERSION
                || !ALGORITHM.equals(header.alg)
                || header.kid == null || header.kid.isBlank()
                || header.wdek == null || header.wdek.isBlank()
                || header.np == null || header.np.isBlank()
                || header.cs != CHUNK_SIZE) {
            throw new FileEncryptionException("Unsupported or invalid IVE1 header");
        }
        return header;
    }

    private byte[] decodeHeaderBytes(String value, int expectedLength, String field) {
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException ex) {
            throw new FileEncryptionException("Malformed IVE1 header " + field, ex);
        }
        if (decoded.length != expectedLength) {
            throw new FileEncryptionException("Invalid IVE1 header " + field + " length");
        }
        return decoded;
    }

    private static byte[] chunkNonce(byte[] np, long chunkIndex) {
        byte[] nonce = new byte[NONCE_PREFIX_BYTES + 4];
        System.arraycopy(np, 0, nonce, 0, NONCE_PREFIX_BYTES);
        putInt(nonce, NONCE_PREFIX_BYTES, chunkIndex);
        return nonce;
    }

    private static byte[] chunkAad(byte[] headerHash, long chunkIndex, boolean last) {
        byte[] aad = new byte[headerHash.length + 4 + 1];
        System.arraycopy(headerHash, 0, aad, 0, headerHash.length);
        putInt(aad, headerHash.length, chunkIndex);
        aad[headerHash.length + 4] = (byte) (last ? 1 : 0);
        return aad;
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] result = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(result, offset, length - offset);
            if (read == -1) {
                return null;
            }
            if (read > 0) {
                offset += read;
            }
        }
        return result;
    }

    private static int readUpTo(InputStream in, byte[] buffer, int max) throws IOException {
        int total = 0;
        while (total < max) {
            int read = in.read(buffer, total, max - total);
            if (read == -1) {
                break;
            }
            if (read > 0) {
                total += read;
            }
        }
        return total;
    }

    private static void writeInt(OutputStream out, int value) throws IOException {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static int readInt(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    private static void putInt(byte[] bytes, int offset, long value) {
        bytes[offset] = (byte) (value >>> 24);
        bytes[offset + 1] = (byte) (value >>> 16);
        bytes[offset + 2] = (byte) (value >>> 8);
        bytes[offset + 3] = (byte) value;
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private static byte[] sha256(byte[] data) {
        return newSha256().digest(data);
    }

    public record EncryptionResult(String sha256, long sizeBytes) {
    }

    public record DecryptionResult(String sha256, long sizeBytes) {
    }

    /**
     * Mutable bean for Jackson header parsing; not exposed outside this class.
     */
    public static class Header {
        public int v;
        public String alg;
        public String kid;
        public String wdek;
        public String np;
        public int cs;

        public Header() {
        }
    }
}
