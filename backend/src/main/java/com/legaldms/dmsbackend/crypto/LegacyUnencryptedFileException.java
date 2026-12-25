package com.legaldms.dmsbackend.crypto;

/**
 * Raised when a stored object does not begin with the IVE1 magic header,
 * indicating a legacy unencrypted file uploaded before envelope encryption.
 */
public class LegacyUnencryptedFileException extends FileEncryptionException {

    public LegacyUnencryptedFileException(String message) {
        super(message);
    }
}
