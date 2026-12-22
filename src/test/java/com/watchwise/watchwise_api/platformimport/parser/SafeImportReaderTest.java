package com.watchwise.watchwise_api.platformimport.parser;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.platformimport.model.ImportArtifactReference;
import com.watchwise.watchwise_api.platformimport.model.StoredImportFile;
import com.watchwise.watchwise_api.platformimport.service.ImportLimits;
import com.watchwise.watchwise_api.platformimport.storage.ImportArtifactReader;
import com.watchwise.watchwise_api.platformimport.storage.ImportTemporaryFiles;
import com.watchwise.watchwise_api.platformimport.storage.PrivateImportFileStore;
import com.watchwise.watchwise_api.platformimport.storage.R2StoreFixture;
import com.watchwise.watchwise_api.platformimport.storage.ReadableImportArtifact;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.*;

class SafeImportReaderTest {
    @TempDir Path root;
    private final Map<SafeImportReader, ReadableImportArtifact> artifacts = new IdentityHashMap<>();
    private final List<ImportTemporaryFiles> temporaryFiles = new ArrayList<>();

    @AfterEach
    void closeArtifacts() {
        artifacts.values().forEach(ReadableImportArtifact::close);
        temporaryFiles.forEach(ImportTemporaryFiles::close);
    }

    private byte[] zip(String[] names, byte[][] contents) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            for (int i = 0; i < names.length; i++) {
                out.putNextEntry(new ZipEntry(names[i]));
                out.write(contents[i]);
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private int findSignature(byte[] archive, int first, int second, int third, int fourth) {
        for (int i = 0; i <= archive.length - 4; i++) {
            if ((archive[i] & 0xff) == first && (archive[i + 1] & 0xff) == second
                    && (archive[i + 2] & 0xff) == third && (archive[i + 3] & 0xff) == fourth) {
                return i;
            }
        }
        throw new AssertionError("ZIP signature was not found");
    }

    private void writeLittleEndianShort(byte[] archive, int offset, int value) {
        archive[offset] = (byte) value;
        archive[offset + 1] = (byte) (value >>> 8);
    }

    private void writeLittleEndianInt(byte[] archive, int offset, int value) {
        archive[offset] = (byte) value;
        archive[offset + 1] = (byte) (value >>> 8);
        archive[offset + 2] = (byte) (value >>> 16);
        archive[offset + 3] = (byte) (value >>> 24);
    }

    private void assertUnsupportedEntryRejected(byte[] archive) throws Exception {
        List<String> seen = new ArrayList<>();
        SafeImportReader reader = reader(archive, new ImportLimits(), seen);

        assertThatThrownBy(() -> reader.forEachEntry(artifact(reader), (name, input) -> seen.add(name)))
                .isInstanceOf(BadRequestException.class);
        assertThat(seen).isEmpty();
    }

    private SafeImportReader reader(byte[] bytes, ImportLimits limits, List<String> names) throws Exception {
        String fixtureId = UUID.randomUUID().toString();
        PrivateImportFileStore store = new PrivateImportFileStore(root.resolve("durable-" + fixtureId), limits);
        StoredImportFile stored = store.store(new ByteArrayInputStream(bytes), limits.maxUploadBytes());
        ImportTemporaryFiles temporary = new ImportTemporaryFiles(root.resolve("temporary-" + fixtureId),
                limits.maxUploadBytes(), 51L * 1024 * 1024, limits.maxConcurrentUploadsPerProcess(),
                limits.maxConcurrentArtifactReadsPerProcess());
        temporaryFiles.add(temporary);
        ReadableImportArtifact artifact = new ImportArtifactReader(store, temporary, limits).open(
                new ImportArtifactReference(stored.key(), stored.bytes(), stored.sha256()));
        SafeImportReader reader = new SafeImportReader(limits);
        artifacts.put(reader, artifact);
        return reader;
    }

    private ReadableImportArtifact artifact(SafeImportReader reader) {
        return artifacts.get(reader);
    }

    @Test
    @DisplayName("[forEachEntry] Should Preserve Relative Paths - When Archive Has A Common Root")
    void shouldPreserveRelativePathsWhenArchiveHasCommonRoot() throws Exception {
        ImportLimits limits = new ImportLimits();
        List<String> names = new ArrayList<>();
        SafeImportReader reader = reader(zip(new String[]{"export/diary.csv", "export/deleted/diary.csv", "export/orphaned/reviews.csv"},
                new byte[][]{{1}, {2}, {3}}), limits, names);
        reader.forEachEntry(artifact(reader), (name, input) -> names.add(name));
        assertThat(names).containsExactlyInAnyOrder("diary.csv", "deleted/diary.csv", "orphaned/reviews.csv");
        assertThat(names).doesNotContain("reviews.csv");
    }

    @Test
    @DisplayName("[forEachEntry] Should Preserve The Common Directory - When It Is Part Of The Export Format")
    void shouldPreserveAnExportDirectoryWhenItContainsAllEntries() throws Exception {
        List<String> names = new ArrayList<>();
        SafeImportReader reader = reader(zip(new String[]{"likes/reviews.csv"}, new byte[][]{{1}}),
                new ImportLimits(), names);

        reader.forEachEntry(artifact(reader), Set.of("likes/"), (name, input) -> names.add(name));

        assertThat(names).containsExactly("likes/reviews.csv");
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Unsafe Names Before Callback - When Any Entry Is Invalid")
    void shouldRejectUnsafeNamesBeforeCallbackWhenAnyEntryIsInvalid() throws Exception {
        for (String name : List.of("../a.csv", "/a.csv", "C:/a.csv", "a\\b.csv", "./a.csv", "x.zip")) {
            List<String> seen = new ArrayList<>();
            SafeImportReader reader = reader(zip(new String[]{"safe.csv", name}, new byte[][]{{1}, {2}}), new ImportLimits(), seen);
            assertThatThrownBy(() -> reader.forEachEntry(artifact(reader), (n, input) -> seen.add(n)))
                    .as(name).isInstanceOf(BadRequestException.class);
            assertThat(seen).isEmpty();
        }
    }

    @Test
    @DisplayName("[forEachEntry] Should Limit Actual Entry And Total Decompressed Bytes - When Payload Exceeds Quota")
    void shouldLimitActualEntryAndTotalDecompressedBytesWhenPayloadExceedsQuota() throws Exception {
        byte[] archive = zip(new String[]{"a.csv", "b.csv"}, new byte[][]{new byte[6], new byte[6]});
        ImportLimits entryLimit = new ImportLimits(1024, 100, 5, 20, 10, 1024, 32, 3, 1024, 4096, 2);
        SafeImportReader entryReader = reader(archive, entryLimit, new ArrayList<>());
        assertThatThrownBy(() -> entryReader.forEachEntry(artifact(entryReader), (n, input) -> {
            try { input.transferTo(java.io.OutputStream.nullOutputStream()); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        })).isInstanceOf(BadRequestException.class);
        ImportLimits totalLimit = new ImportLimits(1024, 10, 8, 20, 10, 1024, 32, 3, 1024, 4096, 2);
        SafeImportReader totalReader = reader(archive, totalLimit, new ArrayList<>());
        assertThatThrownBy(() -> totalReader.forEachEntry(artifact(totalReader), (n, input) -> {
            try { input.transferTo(java.io.OutputStream.nullOutputStream()); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        })).isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Unicode-Normalized Duplicate Paths - Before Calling Consumer")
    void shouldRejectUnicodeNormalizedDuplicatePathsBeforeCallingConsumer() throws Exception {
        List<String> seen = new ArrayList<>();
        byte[] archive = zip(new String[]{"caf\u00e9.csv", "cafe\u0301.csv"}, new byte[][]{{1}, {2}});
        SafeImportReader reader = reader(archive, new ImportLimits(), seen);

        assertThatThrownBy(() -> reader.forEachEntry(artifact(reader), (name, input) -> seen.add(name)))
                .isInstanceOf(BadRequestException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Excess Central Directory Entries - Before Calling Consumer")
    void shouldRejectExcessCentralDirectoryEntriesBeforeCallingConsumer() throws Exception {
        int count = 2001;
        String[] names = new String[count];
        byte[][] contents = new byte[count][];
        for (int i = 0; i < count; i++) {
            names[i] = "items/item-" + i + ".csv";
            contents[i] = new byte[0];
        }
        byte[] archive = zip(names, contents);
        assertThat(archive.length).isLessThan(50 * 1024 * 1024);
        List<String> seen = new ArrayList<>();
        SafeImportReader reader = reader(archive, new ImportLimits(), seen);

        assertThatThrownBy(() -> reader.forEachEntry(artifact(reader), (name, input) -> seen.add(name)))
                .isInstanceOf(BadRequestException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Adversarial Entry Count - Before Materializing Entry Objects")
    void shouldRejectAdversarialEntryCountBeforeMaterializingEntryObjects() throws Exception {
        ImportLimits limits = new ImportLimits();
        Path archivePath = root.resolve("many-entries.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(archivePath))) {
            for (int i = 0; i < 10_000; i++) {
                out.putNextEntry(new ZipEntry("entry-" + i + ".csv"));
                out.closeEntry();
            }
        }
        assertThat(Files.size(archivePath)).isLessThan(limits.maxUploadBytes());

        SafeImportReader reader = reader(Files.readAllBytes(archivePath), limits, new ArrayList<>());
        List<String> seen = new ArrayList<>();

        assertThatThrownBy(() -> reader.forEachEntry(artifact(reader), (name, input) -> seen.add(name)))
                .isInstanceOf(BadRequestException.class);
        assertThat(seen).isEmpty();
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Unix Symlink Metadata - When Archive Marks An Entry As A Link")
    void shouldRejectUnixSymlinkMetadataBeforeCallingConsumer() throws Exception {
        byte[] archive = zip(new String[]{"link.csv"}, new byte[][]{{1}});
        int centralDirectory = findSignature(archive, 0x50, 0x4b, 0x01, 0x02);
        archive[centralDirectory + 5] = 3;
        writeLittleEndianInt(archive, centralDirectory + 38, (0120000 | 0777) << 16);

        assertUnsupportedEntryRejected(archive);
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Encrypted Entry Metadata - When Archive Marks An Entry As Encrypted")
    void shouldRejectEncryptedEntryMetadataBeforeCallingConsumer() throws Exception {
        byte[] archive = zip(new String[]{"encrypted.csv"}, new byte[][]{{1}});
        int localHeader = findSignature(archive, 0x50, 0x4b, 0x03, 0x04);
        int centralDirectory = findSignature(archive, 0x50, 0x4b, 0x01, 0x02);
        archive[localHeader + 6] |= 1;
        archive[centralDirectory + 8] |= 1;

        assertUnsupportedEntryRejected(archive);
    }

    @Test
    @DisplayName("[forEachEntry] Should Reject Unsupported Compression Method - When Archive Uses BZIP2")
    void shouldRejectUnsupportedCompressionMethodBeforeCallingConsumer() throws Exception {
        byte[] archive = zip(new String[]{"unsupported.csv"}, new byte[][]{{1}});
        int localHeader = findSignature(archive, 0x50, 0x4b, 0x03, 0x04);
        int centralDirectory = findSignature(archive, 0x50, 0x4b, 0x01, 0x02);
        writeLittleEndianShort(archive, localHeader + 8, 12);
        writeLittleEndianShort(archive, centralDirectory + 10, 12);

        assertUnsupportedEntryRejected(archive);
    }

    @Test
    @DisplayName("[forEachEntry] Should Validate Actual Entry CRC - When Central Directory Metadata Is Corrupted")
    void shouldValidateActualEntryCrcWhenCentralDirectoryMetadataIsCorrupted() throws Exception {
        byte[] archive = zip(new String[]{"a.csv"}, new byte[][]{{1, 2, 3}});
        byte[] signature = {0x50, 0x4b, 0x01, 0x02};
        int centralDirectoryOffset = -1;
        for (int i = 0; i <= archive.length - signature.length; i++) {
            if (archive[i] == signature[0] && archive[i + 1] == signature[1]
                    && archive[i + 2] == signature[2] && archive[i + 3] == signature[3]) {
                centralDirectoryOffset = i;
                break;
            }
        }
        assertThat(centralDirectoryOffset).isGreaterThanOrEqualTo(0);
        Arrays.fill(archive, centralDirectoryOffset + 16, centralDirectoryOffset + 20, (byte) 0);

        SafeImportReader reader = reader(archive, new ImportLimits(), new ArrayList<>());
        assertThatThrownBy(() -> reader.forEachEntry(artifact(reader), (name, input) -> {}))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("[forEachEntry] Should Retain Reader Ownership - When Consumer Closes Its Entry Stream")
    void shouldRetainReaderOwnershipWhenConsumerClosesItsEntryStream() throws Exception {
        SafeImportReader reader = reader(zip(new String[]{"a.csv"}, new byte[][]{{1, 2, 3}}),
                new ImportLimits(), new ArrayList<>());

        assertThatCode(() -> reader.forEachEntry(artifact(reader), (name, input) -> {
            try {
                input.read();
                input.close();
            } catch (java.io.IOException ex) {
                throw new java.io.UncheckedIOException(ex);
            }
        })).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("[entryNames] Should Preserve The Lists Directory - When It Is The Archive Root")
    void shouldPreserveTheListsDirectoryWhenItIsTheArchiveRoot() throws Exception {
        assertLetterboxdEntryNames("lists/favorites.csv");
    }

    @Test
    @DisplayName("[entryNames] Should Strip Only The Wrapper - When Lists Are In An Export Folder")
    void shouldStripOnlyTheWrapperWhenListsAreInAnExportFolder() throws Exception {
        assertLetterboxdEntryNames("letterboxd-user/lists/favorites.csv");
    }

    private void assertLetterboxdEntryNames(String path) throws Exception {
        SafeImportReader safeReader = reader(zip(new String[]{path}, new byte[][]{{1}}),
                new ImportLimits(), new java.util.ArrayList<>());
        assertThat(safeReader.entryNames(artifact(safeReader),
                com.watchwise.watchwise_api.platformimport.parser.impl.LetterboxdArchiveInspector.EXPORT_DIRECTORIES))
                .containsExactly("lists/favorites.csv");
    }

    @Test
    void readsNamesAndEntriesWithOneRemoteDownload() throws Exception {
        String key = UUID.randomUUID().toString();
        byte[] archive = zip(new String[]{"watchlist.csv"},
                new byte[][]{"Name,Year\nMovie,2020\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)});
        try (var fixture = R2StoreFixture.start(root)) {
            StoredImportFile stored = fixture.store().store(new ByteArrayInputStream(archive), 1024 * 1024, key);
            var artifactReader = new ImportArtifactReader(fixture.store(), fixture.temporary(), new ImportLimits());
            var safeReader = new SafeImportReader(new ImportLimits());
            List<String> consumed = new ArrayList<>();
            try (ReadableImportArtifact artifact = artifactReader.open(
                    new ImportArtifactReference(key, stored.bytes(), stored.sha256()))) {
                List<String> names = safeReader.entryNames(artifact);
                safeReader.forEachEntry(artifact, (name, input) -> consumed.add(name));
                assertThat(consumed).containsAll(names);
            }
            assertThat(fixture.server().requestCount("GET", fixture.objectPath(key))).isEqualTo(1);
            assertThat(fixture.temporary().reservedBytes()).isZero();
        }
    }
}
