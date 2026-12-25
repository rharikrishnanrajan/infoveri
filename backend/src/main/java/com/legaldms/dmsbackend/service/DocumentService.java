package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.crypto.FileEncryptionException;
import com.legaldms.dmsbackend.crypto.FileEncryptionService;
import com.legaldms.dmsbackend.crypto.LegacyUnencryptedFileException;
import com.legaldms.dmsbackend.crypto.UnknownEncryptionKeyException;
import com.legaldms.dmsbackend.domain.enums.ClassificationLevel;
import com.legaldms.dmsbackend.security.CorrelationIdFilter;
import com.legaldms.dmsbackend.storage.StorageException;
import com.legaldms.dmsbackend.storage.StoragePaths;
import com.legaldms.dmsbackend.storage.StorageService;
import com.legaldms.dmsbackend.web.dto.CreateDocumentRequest;
import com.legaldms.dmsbackend.web.dto.DocumentDetailResponse;
import com.legaldms.dmsbackend.web.dto.DocumentVersionResponse;
import com.legaldms.dmsbackend.web.dto.SignVersionRequest;
import com.legaldms.dmsbackend.web.dto.UpdateDocumentRequest;
import com.legaldms.dmsbackend.web.dto.VerifyIntegrityResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Orchestrates the document upload pipeline: read multipart plaintext once,
 * hash + encrypt to temp files, detect/extract with Tika, upload the encrypted
 * object, then commit metadata in one database transaction. Temporary files are
 * always deleted and an uploaded object is removed if the database step fails.
 */
@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);
    private static final long MAX_UPLOAD_BYTES = 50L * 1024 * 1024;

    private final DocumentPersistenceService persistenceService;
    private final StorageService storageService;
    private final FileEncryptionService encryptionService;
    private final FileAnalysisService fileAnalysisService;
    private final AuditService auditService;

    public DocumentService(DocumentPersistenceService persistenceService,
                           StorageService storageService,
                           FileEncryptionService encryptionService,
                           FileAnalysisService fileAnalysisService,
                           AuditService auditService) {
        this.persistenceService = persistenceService;
        this.storageService = storageService;
        this.encryptionService = encryptionService;
        this.fileAnalysisService = fileAnalysisService;
        this.auditService = auditService;
    }

    public DocumentDetailResponse createDocument(CreateDocumentRequest metadata, MultipartFile file,
                                                 UUID userId, String ipAddress) {
        requireFile(file);
        DocumentPersistenceService.NewUploadContext context =
                persistenceService.prepareNewUpload(metadata.caseId(), metadata.retentionPolicyId(),
                        metadata.classification(), userId, ipAddress);

        UUID documentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        String storagePath = StoragePaths.objectName(metadata.caseId(), documentId, 1);

        Path plaintextTemp = null;
        Path encryptedTemp = null;
        try {
            plaintextTemp = Files.createTempFile("infoveri-plain-", ".tmp");
            encryptedTemp = Files.createTempFile("infoveri-enc-", ".ive");
            ProcessedUpload processed = processUpload(file, plaintextTemp, encryptedTemp,
                    storagePath, metadata.classification());
            storageService.upload(storagePath, encryptedTemp);

            DocumentDetailResponse response;
            try {
                response = persistenceService.commitNewDocument(
                        new DocumentPersistenceService.NewDocumentCommand(
                                documentId, versionId, metadata.caseId(), userId, ipAddress,
                                metadata.docType(), metadata.title(), metadata.classification(),
                                metadata.tags(), metadata.retentionPolicyId(),
                                storagePath, processed.fileName(), processed.mimeType(),
                                processed.sizeBytes(), processed.sha256(), processed.extractedText()
                        ));
            } catch (RuntimeException ex) {
                safeDeleteObject(storagePath);
                throw ex;
            }

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("documentId", documentId.toString());
            details.put("versionId", versionId.toString());
            details.put("versionNo", 1);
            details.put("sha256", processed.sha256());
            details.put("sizeBytes", processed.sizeBytes());
            details.put("fileName", processed.fileName());
            details.put("docType", metadata.docType().name());
            details.put("classification", metadata.classification().name());
            auditService.log(AuditService.Action.DOCUMENT_CREATED,
                    userId, context.userEmail(), "DOCUMENT", documentId, metadata.caseId(),
                    details, ipAddress);
            return response;
        } catch (IOException ex) {
            throw new FileEncryptionException("Unable to process uploaded file", ex);
        } finally {
            deleteQuietly(plaintextTemp);
            deleteQuietly(encryptedTemp);
        }
    }

    public DocumentVersionResponse uploadVersion(UUID documentId, MultipartFile file,
                                                 UUID userId, String ipAddress) {
        requireFile(file);
        DocumentPersistenceService.VersionUploadContext context =
                persistenceService.prepareVersionUpload(documentId, userId, ipAddress);
        UUID versionId = UUID.randomUUID();
        String storagePath = StoragePaths.objectName(context.caseId(), context.documentId(), context.versionNo());

        Path plaintextTemp = null;
        Path encryptedTemp = null;
        try {
            plaintextTemp = Files.createTempFile("infoveri-plain-", ".tmp");
            encryptedTemp = Files.createTempFile("infoveri-enc-", ".ive");
            ProcessedUpload processed = processUpload(file, plaintextTemp, encryptedTemp,
                    storagePath, context.classification());
            storageService.upload(storagePath, encryptedTemp);

            DocumentVersionResponse response;
            try {
                response = persistenceService.commitNewVersion(
                        new DocumentPersistenceService.NewVersionCommand(
                                documentId, versionId, context.versionNo(), userId, ipAddress,
                                storagePath, processed.fileName(), processed.mimeType(),
                                processed.sizeBytes(), processed.sha256(), processed.extractedText()
                        ));
            } catch (RuntimeException ex) {
                safeDeleteObject(storagePath);
                throw ex;
            }

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("documentId", documentId.toString());
            details.put("versionId", versionId.toString());
            details.put("versionNo", context.versionNo());
            details.put("sha256", processed.sha256());
            details.put("sizeBytes", processed.sizeBytes());
            details.put("fileName", processed.fileName());
            auditService.log(AuditService.Action.DOCUMENT_VERSION_UPLOADED,
                    userId, context.userEmail(), "DOCUMENT", documentId, context.caseId(),
                    details, ipAddress);
            return response;
        } catch (IOException ex) {
            throw new FileEncryptionException("Unable to process uploaded file", ex);
        } finally {
            deleteQuietly(plaintextTemp);
            deleteQuietly(encryptedTemp);
        }
    }

    public DocumentDetailResponse getDocument(UUID documentId, UUID userId, String ipAddress) {
        return persistenceService.getDocument(documentId, userId, ipAddress);
    }

    public DocumentDetailResponse updateDocument(UUID documentId, UpdateDocumentRequest request,
                                                 UUID userId, String ipAddress) {
        return persistenceService.updateDocument(documentId, request, userId, ipAddress);
    }

    public DocumentDetailResponse updateRetentionPolicy(UUID documentId, UUID retentionPolicyId,
                                                        UUID userId, String ipAddress) {
        return persistenceService.updateRetentionPolicy(documentId, retentionPolicyId, userId, ipAddress);
    }

    public List<DocumentVersionResponse> listVersions(UUID documentId, UUID userId, String ipAddress) {
        return persistenceService.listVersions(documentId, userId, ipAddress);
    }

    public DocumentVersionResponse signVersion(UUID documentId, UUID versionId, SignVersionRequest request,
                                               UUID userId, String ipAddress) {
        return persistenceService.signVersion(documentId, versionId, request, userId, ipAddress);
    }

    public DocumentPersistenceService.VersionSnapshot prepareDownload(UUID documentId, UUID versionId,
                                                                      UUID userId, String ipAddress) {
        return persistenceService.getVersionSnapshot(documentId, versionId, userId, ipAddress);
    }

    public void streamDownload(DocumentPersistenceService.VersionSnapshot snapshot,
                               OutputStream outputStream, String ipAddress) throws IOException {
        TrackingOutputStream tracking = new TrackingOutputStream(outputStream);
        try {
            storageService.download(snapshot.storagePath(), input -> {
                encryptionService.decrypt(input, snapshot.storagePath(), tracking);
                return null;
            });
        } catch (RuntimeException | IOException ex) {
            if (ex instanceof IOException && tracking.writeFailed()) {
                // The client disconnected while receiving plaintext; this is not a decryption failure.
                throw ex;
            }
            Map<String, Object> details = baseSnapshotDetails(snapshot);
            details.put("reason", failureReason(ex));
            auditService.log(AuditService.Action.DECRYPTION_FAILED,
                    snapshot.userId(), snapshot.userEmail(), "DOCUMENT", snapshot.documentId(),
                    snapshot.caseId(), details, ipAddress);
            throw ex;
        }

        Map<String, Object> details = baseSnapshotDetails(snapshot);
        auditService.log(AuditService.Action.DOCUMENT_DOWNLOADED,
                snapshot.userId(), snapshot.userEmail(), "DOCUMENT", snapshot.documentId(),
                snapshot.caseId(), details, ipAddress);
    }

    public VerifyIntegrityResponse verify(UUID documentId, UUID versionId,
                                          UUID userId, String ipAddress) {
        DocumentPersistenceService.VersionSnapshot snapshot =
                persistenceService.getVersionSnapshot(documentId, versionId, userId, ipAddress);
        OffsetDateTime checkedAt = OffsetDateTime.now(ZoneOffset.UTC);
        String requestId = CorrelationIdFilter.currentRequestId();
        boolean encryptionValid = false;
        String actualSha256 = null;
        String reason = null;
        RuntimeException failureToRethrow = null;
        try {
            var result = storageService.download(snapshot.storagePath(), input ->
                    encryptionService.decrypt(input, snapshot.storagePath(), OutputStream.nullOutputStream()));
            encryptionValid = true;
            actualSha256 = result.sha256();
        } catch (LegacyUnencryptedFileException ex) {
            reason = "legacy_unencrypted_file";
            log.warn("Integrity verification failed [requestId={}] for document={} version={}: legacy unencrypted file",
                    requestId, documentId, versionId);
            failureToRethrow = ex;
        } catch (UnknownEncryptionKeyException ex) {
            reason = "unknown_encryption_key";
            log.error("Integrity verification failed [requestId={}] for document={} version={}: {}",
                    requestId, documentId, versionId, ex.getMessage());
            failureToRethrow = ex;
        } catch (FileEncryptionException ex) {
            reason = "decryption_failed";
            log.warn("Integrity verification failed [requestId={}] for document={} version={}: {}",
                    requestId, documentId, versionId, ex.getMessage(), ex);
        } catch (StorageException ex) {
            reason = switch (ex.getClientStatus()) {
                case 404 -> "storage_not_found";
                case 503 -> "storage_unavailable";
                default -> "storage_error";
            };
            log.error("Integrity verification storage failure [requestId={}] for document={} version={}: clientStatus={}, upstreamStatus={}, upstreamMessage={}",
                    requestId, documentId, versionId, ex.getClientStatus(), ex.getUpstreamStatus(), ex.getUpstreamMessage(), ex);
            failureToRethrow = ex;
        } catch (RuntimeException | IOException ex) {
            reason = failureReason(ex);
            log.error("Integrity verification failed [requestId={}] for document={} version={}: {}",
                    requestId, documentId, versionId, ex.getClass().getSimpleName(), ex);
        }
        boolean valid = encryptionValid
                && snapshot.sha256() != null
                && snapshot.sha256().equalsIgnoreCase(actualSha256);

        if (encryptionValid && !valid) {
            reason = "hash_mismatch";
            log.warn("Integrity verification hash mismatch [requestId={}] for document={} version={}: expectedSha256={}, actualSha256={}",
                    requestId, documentId, versionId, snapshot.sha256(), actualSha256);
        }

        Map<String, Object> details = baseSnapshotDetails(snapshot);
        details.put("valid", valid);
        details.put("encryptionValid", encryptionValid);
        details.put("expectedSha256", snapshot.sha256());
        if (actualSha256 != null) {
            details.put("actualSha256", actualSha256);
        }
        if (reason != null) {
            details.put("reason", reason);
        }
        AuditService.Action action = valid
                ? AuditService.Action.INTEGRITY_CHECK_PASSED
                : AuditService.Action.INTEGRITY_CHECK_FAILED;
        auditService.log(action, snapshot.userId(), snapshot.userEmail(),
                "DOCUMENT", snapshot.documentId(), snapshot.caseId(), details, ipAddress);
        if (failureToRethrow != null) {
            throw failureToRethrow;
        }
        return new VerifyIntegrityResponse(valid, encryptionValid,
                snapshot.sha256(), actualSha256, checkedAt);
    }

    private ProcessedUpload processUpload(MultipartFile file, Path plaintextTemp, Path encryptedTemp,
                                          String storagePath, ClassificationLevel classification)
            throws IOException {
        String originalName = sanitizeFileName(file.getOriginalFilename());
        FileEncryptionService.EncryptionResult encrypted;
        try (InputStream raw = file.getInputStream();
             OutputStream plaintextOut = Files.newOutputStream(plaintextTemp)) {
            InputStream limited = new SizeLimitedInputStream(raw, MAX_UPLOAD_BYTES);
            InputStream tee = new TeeInputStream(limited, plaintextOut);
            try (OutputStream encryptedOut = Files.newOutputStream(encryptedTemp)) {
                encrypted = encryptionService.encrypt(tee, storagePath, encryptedOut);
            }
        }

        String mimeType = fileAnalysisService.detectAllowedMimeType(plaintextTemp, originalName);
        String extractedText = classification == ClassificationLevel.SECRET
                ? null
                : fileAnalysisService.extractText(plaintextTemp, mimeType);
        return new ProcessedUpload(originalName, mimeType, encrypted.sizeBytes(),
                encrypted.sha256(), extractedText);
    }

    private void requireFile(MultipartFile file) {
        if (file == null) {
            throw new IllegalArgumentException("File is required");
        }
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new FileTooLargeException("File size exceeds maximum allowed (50MB)");
        }
    }

    private Map<String, Object> baseSnapshotDetails(DocumentPersistenceService.VersionSnapshot snapshot) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("documentId", snapshot.documentId().toString());
        details.put("versionId", snapshot.versionId().toString());
        details.put("versionNo", snapshot.versionNo());
        details.put("sha256", snapshot.sha256());
        details.put("sizeBytes", snapshot.sizeBytes());
        return details;
    }

    private String failureReason(Exception ex) {
        if (ex instanceof FileEncryptionException) {
            return "decryption_failed";
        }
        if (ex instanceof StorageException) {
            return "storage_error";
        }
        if (ex instanceof IOException) {
            return "stream_interrupted";
        }
        return "unexpected_error";
    }

    private void safeDeleteObject(String storagePath) {
        try {
            storageService.delete(storagePath);
        } catch (RuntimeException ex) {
            log.error("Failed to delete uploaded object after database failure: {}",
                    ex.getClass().getSimpleName());
        }
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.debug("Failed to delete temporary upload file: {}", ex.getClass().getSimpleName());
        }
    }

    private String sanitizeFileName(String originalFileName) {
        String name = originalFileName == null ? "" : originalFileName.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("\\p{Cntrl}", "").trim();
        if (name.isEmpty()) {
            name = "upload";
        }
        if (name.length() > 255) {
            name = name.substring(0, 255);
        }
        return name;
    }

    private record ProcessedUpload(
            String fileName,
            String mimeType,
            long sizeBytes,
            String sha256,
            String extractedText
    ) {
    }

    private static final class SizeLimitedInputStream extends FilterInputStream {
        private final long maxBytes;
        private long count;

        private SizeLimitedInputStream(InputStream in, long maxBytes) {
            super(in);
            this.maxBytes = maxBytes;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                advance(1);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int read = super.read(b, off, len);
            if (read > 0) {
                advance(read);
            }
            return read;
        }

        private void advance(long bytes) {
            count += bytes;
            if (count > maxBytes) {
                throw new FileTooLargeException("File size exceeds maximum allowed (50MB)");
            }
        }
    }

    private static final class TrackingOutputStream extends FilterOutputStream {
        private boolean writeFailed;

        private TrackingOutputStream(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            try {
                out.write(b);
            } catch (IOException ex) {
                writeFailed = true;
                throw ex;
            }
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            try {
                out.write(b, off, len);
            } catch (IOException ex) {
                writeFailed = true;
                throw ex;
            }
        }

        @Override
        public void flush() throws IOException {
            try {
                out.flush();
            } catch (IOException ex) {
                writeFailed = true;
                throw ex;
            }
        }

        private boolean writeFailed() {
            return writeFailed;
        }
    }

    private static final class TeeInputStream extends FilterInputStream {
        private final OutputStream copy;

        private TeeInputStream(InputStream in, OutputStream copy) {
            super(in);
            this.copy = copy;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                copy.write(b);
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int read = super.read(b, off, len);
            if (read > 0) {
                copy.write(b, off, read);
            }
            return read;
        }
    }
}
