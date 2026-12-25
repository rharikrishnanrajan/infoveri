package com.legaldms.dmsbackend.service;

import com.legaldms.dmsbackend.crypto.FileEncryptionException;
import com.legaldms.dmsbackend.crypto.FileEncryptionService;
import com.legaldms.dmsbackend.crypto.KeyProvider;
import com.legaldms.dmsbackend.crypto.LegacyUnencryptedFileException;
import com.legaldms.dmsbackend.crypto.UnknownEncryptionKeyException;
import com.legaldms.dmsbackend.domain.enums.ApprovalStatus;
import com.legaldms.dmsbackend.domain.enums.ClassificationLevel;
import com.legaldms.dmsbackend.domain.enums.DocumentType;
import com.legaldms.dmsbackend.storage.StorageException;
import com.legaldms.dmsbackend.storage.StoragePaths;
import com.legaldms.dmsbackend.storage.StorageService;
import com.legaldms.dmsbackend.web.dto.CreateDocumentRequest;
import com.legaldms.dmsbackend.web.dto.DocumentDetailResponse;
import com.legaldms.dmsbackend.web.dto.DocumentPermissionsResponse;
import com.legaldms.dmsbackend.web.dto.DocumentVersionResponse;
import com.legaldms.dmsbackend.web.dto.UserRef;
import com.legaldms.dmsbackend.web.dto.VerifyIntegrityResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentServiceTest {

    private static final byte[] KEY_BYTES = new byte[32];

    static {
        for (int i = 0; i < KEY_BYTES.length; i++) {
            KEY_BYTES[i] = (byte) (i + 1);
        }
    }

    private DocumentPersistenceService persistenceService;
    private InMemoryStorageService storageService;
    private FileEncryptionService encryptionService;
    private AuditService auditService;
    private DocumentService documentService;
    private UUID userId;
    private UUID caseId;

    @BeforeEach
    void setUp() {
        persistenceService = mock(DocumentPersistenceService.class);
        storageService = new InMemoryStorageService();
        encryptionService = new FileEncryptionService(new FixedKeyProvider("k1", KEY_BYTES));
        auditService = mock(AuditService.class);
        documentService = new DocumentService(persistenceService, storageService, encryptionService,
                new FileAnalysisService(), auditService);
        userId = UUID.randomUUID();
        caseId = UUID.randomUUID();
    }

    @Test
    void createDocumentEncryptsUploadsAndCommitsMetadata() throws Exception {
        String plaintext = "searchable evidence text";
        MultipartFileBuilder file = new MultipartFileBuilder("evidence.txt",
                "C:\\fakepath\\evidence.txt", plaintext.getBytes(StandardCharsets.UTF_8));
        when(persistenceService.prepareNewUpload(eq(caseId), eq(null), eq(ClassificationLevel.CONFIDENTIAL),
                eq(userId), eq("127.0.0.1")))
                .thenReturn(new DocumentPersistenceService.NewUploadContext(caseId, userId, "user@example.test"));
        ArgumentCaptor<DocumentPersistenceService.NewDocumentCommand> commandCaptor =
                ArgumentCaptor.forClass(DocumentPersistenceService.NewDocumentCommand.class);
        when(persistenceService.commitNewDocument(commandCaptor.capture()))
                .thenAnswer(invocation -> {
                    var command = invocation.getArgument(0, DocumentPersistenceService.NewDocumentCommand.class);
                    return dummyDetail(command.documentId());
                });

        CreateDocumentRequest metadata = new CreateDocumentRequest(caseId, DocumentType.EVIDENCE_RECORD,
                "Evidence", ClassificationLevel.CONFIDENTIAL, List.of("tag"), null);
        DocumentDetailResponse response = documentService.createDocument(
                metadata, file.toMultipartFile(), userId, "127.0.0.1");

        assertThat(response.id()).isNotNull();
        var command = commandCaptor.getValue();
        String expectedPath = StoragePaths.objectName(caseId, command.documentId(), 1);
        assertThat(command.storagePath()).isEqualTo(expectedPath);
        assertThat(command.fileName()).isEqualTo("evidence.txt");
        assertThat(command.mimeType()).isEqualTo("text/plain");
        assertThat(command.sizeBytes()).isEqualTo(plaintext.length());
        assertThat(command.sha256()).isEqualTo(sha256Hex(plaintext.getBytes(StandardCharsets.UTF_8)));
        assertThat(command.extractedText()).isEqualTo(plaintext);

        byte[] uploaded = storageService.objects.get(expectedPath);
        assertThat(uploaded).startsWith("IVE1".getBytes(StandardCharsets.US_ASCII));
        assertThat(new String(uploaded, StandardCharsets.ISO_8859_1)).doesNotContain(plaintext);

        verify(auditService).log(eq(AuditService.Action.DOCUMENT_CREATED), eq(userId),
                eq("user@example.test"), eq("DOCUMENT"), eq(command.documentId()), eq(caseId),
                anyMap(), eq("127.0.0.1"));
    }

    @Test
    void secretDocumentIsNotIndexedByContent() {
        when(persistenceService.prepareNewUpload(eq(caseId), eq(null), eq(ClassificationLevel.SECRET),
                eq(userId), eq("127.0.0.1")))
                .thenReturn(new DocumentPersistenceService.NewUploadContext(caseId, userId, "user@example.test"));
        ArgumentCaptor<DocumentPersistenceService.NewDocumentCommand> commandCaptor =
                ArgumentCaptor.forClass(DocumentPersistenceService.NewDocumentCommand.class);
        when(persistenceService.commitNewDocument(commandCaptor.capture()))
                .thenAnswer(invocation -> dummyDetail(UUID.randomUUID()));

        CreateDocumentRequest metadata = new CreateDocumentRequest(caseId, DocumentType.MEMO,
                "Secret memo", ClassificationLevel.SECRET, List.of(), null);
        documentService.createDocument(metadata,
                new MockMultipartFile("file", "memo.txt", "text/plain",
                        "secret body".getBytes(StandardCharsets.UTF_8)),
                userId, "127.0.0.1");

        assertThat(commandCaptor.getValue().extractedText()).isNull();
    }

    @Test
    void rejectsDisallowedContentTypeBeforeUploadOrDatabase() {
        when(persistenceService.prepareNewUpload(eq(caseId), eq(null), eq(ClassificationLevel.CONFIDENTIAL),
                eq(userId), eq("127.0.0.1")))
                .thenReturn(new DocumentPersistenceService.NewUploadContext(caseId, userId, "user@example.test"));
        CreateDocumentRequest metadata = new CreateDocumentRequest(caseId, DocumentType.OTHER,
                "HTML", ClassificationLevel.PUBLIC, null, null);

        assertThatThrownBy(() -> documentService.createDocument(metadata,
                new MockMultipartFile("file", "evil.txt", "text/plain",
                        "<html><body>not allowed</body></html>".getBytes(StandardCharsets.UTF_8)),
                userId, "127.0.0.1"))
                .isInstanceOf(UnsupportedFileTypeException.class);

        assertThat(storageService.objects).isEmpty();
        verify(persistenceService, never()).commitNewDocument(any());
        verify(auditService, never()).log(any(), any(), any(), any(), any(), anyMap(), any());
    }

    @Test
    void deletesUploadedObjectWhenDatabaseCommitFails() {
        when(persistenceService.prepareNewUpload(eq(caseId), eq(null), eq(ClassificationLevel.CONFIDENTIAL),
                eq(userId), eq("127.0.0.1")))
                .thenReturn(new DocumentPersistenceService.NewUploadContext(caseId, userId, "user@example.test"));
        when(persistenceService.commitNewDocument(any())).thenThrow(new IllegalStateException("db failed"));
        CreateDocumentRequest metadata = new CreateDocumentRequest(caseId, DocumentType.MEMO,
                "Memo", ClassificationLevel.CONFIDENTIAL, null, null);

        assertThatThrownBy(() -> documentService.createDocument(metadata,
                new MockMultipartFile("file", "memo.txt", "text/plain",
                        "memo".getBytes(StandardCharsets.UTF_8)),
                userId, "127.0.0.1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("db failed");

        assertThat(storageService.objects).isEmpty();
    }

    @Test
    void downloadStreamsPlaintextAndAuditsSuccess() throws Exception {
        byte[] plaintext = "download content".getBytes(StandardCharsets.UTF_8);
        StorageFixture fixture = encryptFixture(plaintext);
        when(persistenceService.getVersionSnapshot(fixture.snapshot.documentId(), fixture.snapshot.versionId(),
                userId, "127.0.0.1")).thenReturn(fixture.snapshot);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        documentService.streamDownload(fixture.snapshot, out, "127.0.0.1");

        assertThat(out.toByteArray()).isEqualTo(plaintext);
        verify(auditService).log(eq(AuditService.Action.DOCUMENT_DOWNLOADED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(fixture.snapshot.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void tamperedDownloadReleasesNoPlaintextAndAuditsDecryptionFailure() throws Exception {
        byte[] plaintext = "do not leak this".getBytes(StandardCharsets.UTF_8);
        StorageFixture fixture = encryptFixture(plaintext);
        byte[] tampered = fixture.encrypted.clone();
        tampered[tampered.length - 1] ^= 0x01;
        storageService.objects.put(fixture.snapshot.storagePath(), tampered);
        when(persistenceService.getVersionSnapshot(fixture.snapshot.documentId(), fixture.snapshot.versionId(),
                userId, "127.0.0.1")).thenReturn(fixture.snapshot);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThatThrownBy(() -> documentService.streamDownload(fixture.snapshot, out, "127.0.0.1"))
                .isInstanceOf(FileEncryptionException.class);
        assertThat(out.size()).isZero();
        verify(auditService).log(eq(AuditService.Action.DECRYPTION_FAILED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(fixture.snapshot.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));
        verify(auditService, never()).log(eq(AuditService.Action.DOCUMENT_DOWNLOADED),
                any(), any(), any(), any(), any(), anyMap(), any());
    }

    @Test
    void verifyReportsValidAndInvalidStatesAndAudits() throws Exception {
        byte[] plaintext = "verify me".getBytes(StandardCharsets.UTF_8);
        StorageFixture fixture = encryptFixture(plaintext);
        when(persistenceService.getVersionSnapshot(fixture.snapshot.documentId(), fixture.snapshot.versionId(),
                userId, "127.0.0.1")).thenReturn(fixture.snapshot);

        VerifyIntegrityResponse valid = documentService.verify(fixture.snapshot.documentId(),
                fixture.snapshot.versionId(), userId, "127.0.0.1");
        assertThat(valid.valid()).isTrue();
        assertThat(valid.encryptionValid()).isTrue();
        assertThat(valid.actualSha256()).isEqualTo(fixture.snapshot.sha256());
        assertThat(valid.checkedAt()).isNotNull();
        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_PASSED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(fixture.snapshot.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));

        byte[] tampered = fixture.encrypted.clone();
        tampered[tampered.length - 1] ^= 0x01;
        storageService.objects.put(fixture.snapshot.storagePath(), tampered);

        VerifyIntegrityResponse invalid = documentService.verify(fixture.snapshot.documentId(),
                fixture.snapshot.versionId(), userId, "127.0.0.1");
        assertThat(invalid.valid()).isFalse();
        assertThat(invalid.encryptionValid()).isFalse();
        assertThat(invalid.actualSha256()).isNull();
        assertThat(invalid.expectedSha256()).isEqualTo(fixture.snapshot.sha256());
        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_FAILED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(fixture.snapshot.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void verifyReportsHashMismatchWhileEncryptionRemainsValid() throws Exception {
        byte[] plaintext = "hash mismatch".getBytes(StandardCharsets.UTF_8);
        StorageFixture fixture = encryptFixture(plaintext);
        var original = fixture.snapshot;
        var mismatched = new DocumentPersistenceService.VersionSnapshot(
                original.documentId(), original.versionId(), original.versionNo(), original.caseId(),
                original.storagePath(), original.fileName(), original.mimeType(), original.sizeBytes(),
                "0".repeat(64), original.userId(), original.userEmail());
        when(persistenceService.getVersionSnapshot(mismatched.documentId(), mismatched.versionId(),
                userId, "127.0.0.1")).thenReturn(mismatched);

        VerifyIntegrityResponse response = documentService.verify(
                mismatched.documentId(), mismatched.versionId(), userId, "127.0.0.1");

        assertThat(response.valid()).isFalse();
        assertThat(response.encryptionValid()).isTrue();
        assertThat(response.expectedSha256()).isEqualTo("0".repeat(64));
        assertThat(response.actualSha256()).isEqualTo(fixture.snapshot.sha256());
        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_FAILED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(mismatched.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void roundTripUploadThenVerifyReturnsValidTrue() throws Exception {
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n"
                .getBytes(StandardCharsets.US_ASCII);
        when(persistenceService.prepareNewUpload(eq(caseId), eq(null), eq(ClassificationLevel.CONFIDENTIAL),
                eq(userId), eq("127.0.0.1")))
                .thenReturn(new DocumentPersistenceService.NewUploadContext(caseId, userId, "user@example.test"));
        ArgumentCaptor<DocumentPersistenceService.NewDocumentCommand> commandCaptor =
                ArgumentCaptor.forClass(DocumentPersistenceService.NewDocumentCommand.class);
        when(persistenceService.commitNewDocument(commandCaptor.capture()))
                .thenAnswer(invocation -> {
                    var cmd = invocation.getArgument(0, DocumentPersistenceService.NewDocumentCommand.class);
                    return dummyDetail(cmd.documentId());
                });

        CreateDocumentRequest metadata = new CreateDocumentRequest(caseId, DocumentType.FIR,
                "Round Trip PDF", ClassificationLevel.CONFIDENTIAL, List.of(), null);
        documentService.createDocument(metadata,
                new MockMultipartFile("file", "sample.pdf", "application/pdf", pdfBytes),
                userId, "127.0.0.1");

        var cmd = commandCaptor.getValue();
        var snapshot = new DocumentPersistenceService.VersionSnapshot(
                cmd.documentId(), cmd.versionId(), 1, caseId,
                cmd.storagePath(), cmd.fileName(), cmd.mimeType(), cmd.sizeBytes(), cmd.sha256(),
                userId, "user@example.test");
        when(persistenceService.getVersionSnapshot(cmd.documentId(), cmd.versionId(), userId, "127.0.0.1"))
                .thenReturn(snapshot);

        VerifyIntegrityResponse result = documentService.verify(
                cmd.documentId(), cmd.versionId(), userId, "127.0.0.1");

        assertThat(result.valid()).isTrue();
        assertThat(result.encryptionValid()).isTrue();
        assertThat(result.expectedSha256()).isEqualTo(cmd.sha256());
        assertThat(result.actualSha256()).isEqualTo(cmd.sha256());
        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_PASSED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(cmd.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void verifyThrowsClearErrorWhenObjectMissingInStorage() throws Exception {
        byte[] plaintext = "missing object".getBytes(StandardCharsets.UTF_8);
        StorageFixture fixture = encryptFixture(plaintext);
        storageService.objects.remove(fixture.snapshot.storagePath());
        when(persistenceService.getVersionSnapshot(fixture.snapshot.documentId(), fixture.snapshot.versionId(),
                userId, "127.0.0.1")).thenReturn(fixture.snapshot);

        assertThatThrownBy(() -> documentService.verify(
                fixture.snapshot.documentId(), fixture.snapshot.versionId(), userId, "127.0.0.1"))
                .isInstanceOf(StorageException.class)
                .satisfies(ex -> assertThat(((StorageException) ex).getClientStatus()).isEqualTo(404));

        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_FAILED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(fixture.snapshot.documentId()), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void verifyThrowsClearErrorForWrongKeyId() throws Exception {
        byte[] plaintext = "wrong key id".getBytes(StandardCharsets.UTF_8);
        FileEncryptionService otherKeyService = new FileEncryptionService(
                new FixedKeyProvider("k99", KEY_BYTES));
        UUID documentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        String storagePath = StoragePaths.objectName(caseId, documentId, 1);
        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        var encResult = otherKeyService.encrypt(
                new ByteArrayInputStream(plaintext), storagePath, encrypted);
        storageService.objects.put(storagePath, encrypted.toByteArray());
        var snapshot = new DocumentPersistenceService.VersionSnapshot(
                documentId, versionId, 1, caseId, storagePath, "sample.txt", "text/plain",
                (long) plaintext.length, encResult.sha256(), userId, "user@example.test");
        when(persistenceService.getVersionSnapshot(documentId, versionId, userId, "127.0.0.1"))
                .thenReturn(snapshot);

        assertThatThrownBy(() -> documentService.verify(documentId, versionId, userId, "127.0.0.1"))
                .isInstanceOf(UnknownEncryptionKeyException.class)
                .hasMessageContaining("Unknown key");

        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_FAILED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(documentId), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void verifyThrowsClearErrorForLegacyUnencryptedFile() throws Exception {
        byte[] legacyPdf = "%PDF-1.4\nlegacy unencrypted".getBytes(StandardCharsets.US_ASCII);
        UUID documentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        String storagePath = StoragePaths.objectName(caseId, documentId, 1);
        storageService.objects.put(storagePath, legacyPdf);
        var snapshot = new DocumentPersistenceService.VersionSnapshot(
                documentId, versionId, 1, caseId, storagePath, "legacy.pdf", "application/pdf",
                (long) legacyPdf.length, sha256Hex(legacyPdf), userId, "user@example.test");
        when(persistenceService.getVersionSnapshot(documentId, versionId, userId, "127.0.0.1"))
                .thenReturn(snapshot);

        assertThatThrownBy(() -> documentService.verify(documentId, versionId, userId, "127.0.0.1"))
                .isInstanceOf(LegacyUnencryptedFileException.class)
                .hasMessage("Legacy unencrypted file");

        verify(auditService).log(eq(AuditService.Action.INTEGRITY_CHECK_FAILED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(documentId), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    @Test
    void clientWriteFailureDoesNotMasqueradeAsDecryptionFailure() throws Exception {
        byte[] plaintext = "client disconnected".getBytes(StandardCharsets.UTF_8);
        StorageFixture fixture = encryptFixture(plaintext);
        OutputStream failing = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("client disconnected");
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                throw new IOException("client disconnected");
            }
        };

        assertThatThrownBy(() -> documentService.streamDownload(fixture.snapshot, failing, "127.0.0.1"))
                .isInstanceOf(IOException.class);

        verify(auditService, never()).log(eq(AuditService.Action.DECRYPTION_FAILED),
                any(), any(), any(), any(), any(), anyMap(), any());
        verify(auditService, never()).log(eq(AuditService.Action.DOCUMENT_DOWNLOADED),
                any(), any(), any(), any(), any(), anyMap(), any());
    }

    @Test
    void uploadVersionUsesNextVersionPathAndAudits() throws Exception {
        UUID documentId = UUID.randomUUID();
        when(persistenceService.prepareVersionUpload(documentId, userId, "127.0.0.1"))
                .thenReturn(new DocumentPersistenceService.VersionUploadContext(
                        documentId, caseId, 2, ClassificationLevel.CONFIDENTIAL, userId, "user@example.test"));
        ArgumentCaptor<DocumentPersistenceService.NewVersionCommand> commandCaptor =
                ArgumentCaptor.forClass(DocumentPersistenceService.NewVersionCommand.class);
        UUID versionId = UUID.randomUUID();
        when(persistenceService.commitNewVersion(commandCaptor.capture()))
                .thenAnswer(invocation -> dummyVersion(versionId, 2));

        DocumentVersionResponse response = documentService.uploadVersion(documentId,
                new MockMultipartFile("file", "v2.txt", "text/plain",
                        "version two".getBytes(StandardCharsets.UTF_8)),
                userId, "127.0.0.1");

        var command = commandCaptor.getValue();
        assertThat(command.expectedVersionNo()).isEqualTo(2);
        assertThat(command.storagePath()).isEqualTo(StoragePaths.objectName(caseId, documentId, 2));
        assertThat(command.extractedText()).isEqualTo("version two");
        assertThat(response.versionNo()).isEqualTo(2);
        verify(auditService).log(eq(AuditService.Action.DOCUMENT_VERSION_UPLOADED),
                eq(userId), eq("user@example.test"), eq("DOCUMENT"),
                eq(documentId), eq(caseId), anyMap(), eq("127.0.0.1"));
    }

    private StorageFixture encryptFixture(byte[] plaintext) throws Exception {
        UUID documentId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        String storagePath = StoragePaths.objectName(caseId, documentId, 1);
        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        FileEncryptionService.EncryptionResult result = encryptionService.encrypt(
                new ByteArrayInputStream(plaintext), storagePath, encrypted);
        byte[] encryptedBytes = encrypted.toByteArray();
        storageService.objects.put(storagePath, encryptedBytes);
        var snapshot = new DocumentPersistenceService.VersionSnapshot(
                documentId, versionId, 1, caseId, storagePath, "sample.txt", "text/plain",
                (long) plaintext.length, result.sha256(), userId, "user@example.test");
        return new StorageFixture(snapshot, encryptedBytes);
    }

    private DocumentDetailResponse dummyDetail(UUID documentId) {
        return new DocumentDetailResponse(documentId, caseId, "CASE-1", DocumentType.MEMO, "Title",
                ClassificationLevel.CONFIDENTIAL, List.of(), ApprovalStatus.NOT_REQUESTED, null,
                null, null, new UserRef(userId, "User"), null, null, DocumentPermissionsResponse.none());
    }

    private DocumentVersionResponse dummyVersion(UUID versionId, int versionNo) {
        return new DocumentVersionResponse(versionId, versionNo, "v2.txt", "text/plain", 11L,
                "hash", false, null, null, null, new UserRef(userId, "User"), null);
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private record StorageFixture(DocumentPersistenceService.VersionSnapshot snapshot, byte[] encrypted) {
    }

    private static final class FixedKeyProvider implements KeyProvider {
        private final String activeId;
        private final SecretKey key;

        private FixedKeyProvider(String activeId, byte[] keyBytes) {
            this.activeId = activeId;
            this.key = new SecretKeySpec(keyBytes, "AES");
        }

        @Override
        public String getActiveKeyId() {
            return activeId;
        }

        @Override
        public SecretKey getKey(String keyId) {
            if (!activeId.equals(keyId)) {
                throw new UnknownEncryptionKeyException("Unknown key");
            }
            return key;
        }
    }

    private static final class InMemoryStorageService implements StorageService {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

        @Override
        public void upload(String objectName, Path file) {
            try {
                objects.put(objectName, Files.readAllBytes(file));
            } catch (IOException ex) {
                throw new StorageException("read failed", ex);
            }
        }

        @Override
        public <T> T download(String objectName, StreamReader<T> reader) throws IOException {
            byte[] data = objects.get(objectName);
            if (data == null) {
                throw new StorageException("Storage object not found during download", null,
                        404, "STORAGE_OBJECT_NOT_FOUND", 404, "Object not found", false);
            }
            return reader.read(new ByteArrayInputStream(data));
        }

        @Override
        public void delete(String objectName) {
            objects.remove(objectName);
        }
    }

    /** Keeps test construction explicit without obscuring the MockMultipartFile API. */
    private static final class MultipartFileBuilder {
        private final String originalName;
        private final byte[] content;

        private MultipartFileBuilder(String name, String originalName, byte[] content) {
            this.originalName = originalName;
            this.content = content;
        }

        private org.springframework.web.multipart.MultipartFile toMultipartFile() {
            return new MockMultipartFile("file", originalName, "text/plain", content);
        }
    }
}
