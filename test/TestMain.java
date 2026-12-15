import com.speedrunigtcleaner.RecordsCleaner;
import com.speedrunigtcleaner.LogsCleaner;
import com.speedrunigtcleaner.ScreenshotsCleaner;
import com.speedrunigtcleaner.ScreenshotsDetector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Standalone test for RecordsCleaner, LogsCleaner and ScreenshotsCleaner (no Jingle dependency).
 */
public class TestMain {

    public static void main(String[] args) throws IOException {
        testRecordsCleaner();
        testLogsCleaner();
        testScreenshotsCleaner();
        testScreenshotsDetector();
        System.out.println("\nALL TESTS PASSED");
    }

    // ==================================================================
    // RecordsCleaner tests
    // ==================================================================

    private static void testRecordsCleaner() throws IOException {
        System.out.println("=== RecordsCleaner tests ===");
        Path temp = Files.createTempDirectory("records-cleaner-test");
        Path records = temp.resolve("records");
        Files.createDirectories(records);

        // --- Create record files (UUID-named, with "final_igt" in content) ---
        Path recA = writeRecord(records, 1000);
        Path recB = writeRecord(records, 2000);
        Path sub = records.resolve("sub");
        Files.createDirectories(sub);
        Path recC = writeRecord(sub, 3000);

        // --- Create non-record files (should NOT be deleted) ---
        Path userTxt = records.resolve("my-notes.txt");
        Files.write(userTxt, new byte[999]);
        Path userJson = records.resolve("manual.json");
        Files.write(userJson, "{\"hello\":1}".getBytes(StandardCharsets.UTF_8));
        Path fakeRecord = records.resolve(UUID.randomUUID() + ".json");
        Files.write(fakeRecord, "{\"not_a_record\":true}".getBytes(StandardCharsets.UTF_8));

        Path outsideFile = temp.resolve("keep.txt");
        Files.write(outsideFile, new byte[999]);

        // --- Test isRecordFileName / isRecordFile ---
        System.out.println("[test] --- isRecordFile tests ---");
        check(RecordsCleaner.isRecordFileName(recA), "record file should match name pattern");
        check(RecordsCleaner.isRecordFile(recA), "record file should pass full check");
        check(!RecordsCleaner.isRecordFileName(userTxt), "txt file should not match name pattern");
        check(!RecordsCleaner.isRecordFileName(userJson), "manual.json should not match name pattern");
        check(RecordsCleaner.isRecordFileName(fakeRecord), "fake record should match name pattern (UUID)");
        check(!RecordsCleaner.isRecordFile(fakeRecord), "fake record should fail content check");
        check(!RecordsCleaner.isRecordFile(temp.resolve("nope")), "non-existent file should be false");

        // --- Test size/count ---
        System.out.println("[test] --- size/count tests ---");
        long size = RecordsCleaner.getFolderSize(records);
        int count = RecordsCleaner.countFiles(records);
        System.out.println("[test] size=" + size + " count=" + count);
        check(size == 6000, "size should be 6000 (only record files)");
        check(count == 3, "count should be 3 (only record files, not user files)");

        // --- Test clean (no keep) ---
        System.out.println("[test] --- clean test ---");
        RecordsCleaner.CleanResult result = RecordsCleaner.clean(records);
        System.out.println("[test] deleted=" + result.filesDeleted + " freed=" + result.bytesFreed
                + " failures=" + result.failures + " skipped=" + result.filesSkipped);
        check(result.filesDeleted == 3, "should delete 3 record files");
        check(result.bytesFreed == 6000, "should free 6000 bytes");
        check(result.failures == 0, "should have 0 failures");
        check(result.filesSkipped == 3, "should skip 3 non-record files (txt, manual.json, fake)");
        check(Files.exists(records), "records dir must be KEPT");
        check(!Files.exists(sub), "empty subdir should be deleted");
        check(Files.exists(userTxt), "user txt file must NOT be deleted");
        check(Files.exists(userJson), "user json file must NOT be deleted");
        check(Files.exists(fakeRecord), "fake record (wrong content) must NOT be deleted");
        check(Files.exists(outsideFile), "file outside folder must be untouched");
        check(RecordsCleaner.countFiles(records) == 0, "should have 0 record files after clean");

        // --- Test missing folder ---
        RecordsCleaner.CleanResult r2 = RecordsCleaner.clean(temp.resolve("nope"));
        check(r2.filesDeleted == 0, "missing folder should be a no-op");

        // --- keepRecent tests ---
        System.out.println("[test] --- keepRecent tests ---");
        Path records2 = temp.resolve("records2");
        Files.createDirectories(records2);
        Path[] files = new Path[5];
        for (int i = 0; i < 5; i++) {
            files[i] = writeRecord(records2, 100 * (i + 1));
            Files.setLastModifiedTime(files[i], FileTime.from(1000L + i, TimeUnit.SECONDS));
        }
        Path userFile2 = records2.resolve("user.txt");
        Files.write(userFile2, new byte[500]);

        RecordsCleaner.CleanResult r3 = RecordsCleaner.clean(records2, 2);
        System.out.println("[test] keepRecent=2: deleted=" + r3.filesDeleted + " freed=" + r3.bytesFreed
                + " skipped=" + r3.filesSkipped);
        check(r3.filesDeleted == 3, "keepRecent=2 should delete 3 record files");
        check(r3.bytesFreed == 100 + 200 + 300, "should free 600 bytes (file0+file1+file2)");
        check(r3.filesSkipped == 1, "should skip 1 non-record file (user.txt)");
        check(Files.exists(files[3]), "file3 (4th newest) should be KEPT");
        check(Files.exists(files[4]), "file4 (newest) should be KEPT");
        check(!Files.exists(files[0]), "file0 (oldest) should be deleted");
        check(!Files.exists(files[1]), "file1 should be deleted");
        check(!Files.exists(files[2]), "file2 should be deleted");
        check(Files.exists(userFile2), "non-record file should NOT be deleted");
        check(RecordsCleaner.countFiles(records2) == 2, "should have 2 record files remaining");

        RecordsCleaner.CleanResult r4 = RecordsCleaner.clean(records2, 10);
        check(r4.filesDeleted == 0, "keepRecent=10 on 2 files should delete 0");
        check(RecordsCleaner.countFiles(records2) == 2, "both files should still exist");

        RecordsCleaner.CleanResult r5 = RecordsCleaner.clean(records2, 0);
        check(r5.filesDeleted == 2, "keepRecent=0 should delete all 2 record files");
        check(Files.exists(userFile2), "non-record file should still exist after keepRecent=0 clean");
        check(RecordsCleaner.countFiles(records2) == 0, "should have 0 record files");

        RecordsCleaner.CleanResult r6 = RecordsCleaner.clean(temp.resolve("nope2"), 5);
        check(r6.filesDeleted == 0, "keepRecent on missing folder should be a no-op");

        // Cleanup
        Files.deleteIfExists(userTxt);
        Files.deleteIfExists(userJson);
        Files.deleteIfExists(fakeRecord);
        Files.deleteIfExists(records);
        Files.deleteIfExists(userFile2);
        Files.deleteIfExists(records2);
        Files.deleteIfExists(outsideFile);
        Files.deleteIfExists(temp);
        System.out.println("[test] RecordsCleaner tests passed.\n");
    }

    // ==================================================================
    // LogsCleaner tests
    // ==================================================================

    private static void testLogsCleaner() throws IOException {
        System.out.println("=== LogsCleaner tests ===");
        Path temp = Files.createTempDirectory("logs-cleaner-test");
        Path logsDir = temp.resolve("logs");
        Files.createDirectories(logsDir);

        // --- Create active logs (should NEVER be deleted) ---
        Path latestLog = logsDir.resolve("latest.log");
        Files.write(latestLog, "current log content".getBytes(StandardCharsets.UTF_8));
        Path debugLog = logsDir.resolve("debug.log");
        Files.write(debugLog, "current debug content".getBytes(StandardCharsets.UTF_8));

        // --- Create log archives (*.log.gz, should be deleted) ---
        Path[] archives = new Path[6];
        for (int i = 0; i < 6; i++) {
            archives[i] = logsDir.resolve("2024-01-" + String.format("%02d", i + 1) + "-1.log.gz");
            Files.write(archives[i], ("compressed log " + i).getBytes(StandardCharsets.UTF_8));
            // Set distinct modification times: archives[0] oldest, archives[5] newest
            Files.setLastModifiedTime(archives[i], FileTime.from(1000L + i, TimeUnit.SECONDS));
        }

        // --- Create debug log archives ---
        Path debugArchive = logsDir.resolve("debug-2024-01-01-1.log.gz");
        Files.write(debugArchive, "compressed debug log".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(debugArchive, FileTime.from(500L, TimeUnit.SECONDS)); // oldest

        // --- Create non-log files (should be skipped) ---
        Path lockFile = logsDir.resolve("latest.log.lck");
        Files.write(lockFile, new byte[0]);
        Path readmeFile = logsDir.resolve("README.txt");
        Files.write(readmeFile, "not a log".getBytes(StandardCharsets.UTF_8));

        // --- Create user-placed files that LOOK like logs (must be skipped) ---
        Path userLog = logsDir.resolve("mynotes.log");
        Files.write(userLog, "user's own log".getBytes(StandardCharsets.UTF_8));
        Path userGz = logsDir.resolve("backup.log.gz");
        Files.write(userGz, "user's backup".getBytes(StandardCharsets.UTF_8));
        // User-placed folder must survive cleanup too
        Path userDir = logsDir.resolve("user-data");
        Files.createDirectories(userDir);
        Path userFileInDir = userDir.resolve("keepme.txt");
        Files.write(userFileInDir, "keep".getBytes(StandardCharsets.UTF_8));

        // --- Test isActiveLog / isLogArchive / isDeletableLog ---
        System.out.println("[test] --- file type tests ---");
        check(LogsCleaner.isActiveLog(latestLog), "latest.log should be active");
        check(LogsCleaner.isActiveLog(debugLog), "debug.log should be active");
        check(!LogsCleaner.isActiveLog(archives[0]), "archive should not be active");
        check(LogsCleaner.isLogArchive(archives[0]), "archive should be log archive");
        check(LogsCleaner.isLogArchive(debugArchive), "debug archive should be log archive");
        check(!LogsCleaner.isLogArchive(latestLog), "latest.log should not be log archive");
        check(LogsCleaner.isDeletableLog(archives[0]), "archive should be deletable");
        check(LogsCleaner.isDeletableLog(debugArchive), "debug archive should be deletable");
        check(!LogsCleaner.isDeletableLog(latestLog), "latest.log should NOT be deletable");
        check(!LogsCleaner.isDeletableLog(debugLog), "debug.log should NOT be deletable");
        check(!LogsCleaner.isDeletableLog(lockFile), ".lck file should NOT be deletable");
        check(!LogsCleaner.isDeletableLog(readmeFile), "README.txt should NOT be deletable");
        check(!LogsCleaner.isDeletableLog(userLog), "user .log file should NOT be deletable");
        check(!LogsCleaner.isDeletableLog(userGz), "user .log.gz file should NOT be deletable");
        check(!LogsCleaner.isDeletableLog(temp.resolve("nope")), "non-existent should not be deletable");

        // --- Test size/count ---
        System.out.println("[test] --- size/count tests ---");
        long logSize = LogsCleaner.getLogsSize(logsDir);
        int logCount = LogsCleaner.countLogFiles(logsDir);
        System.out.println("[test] logSize=" + logSize + " logCount=" + logCount);
        check(logCount == 7, "should count 7 deletable log files (6 archives + 1 debug archive)");
        check(logSize > 0, "log size should be > 0");

        // --- Test cleanLogs with keepRecent=5 ---
        System.out.println("[test] --- cleanLogs keepRecent=5 test ---");
        // Recreate archives (previous test didn't delete them, but let's verify state)
        check(logCount == 7, "should still have 7 archives before clean");
        LogsCleaner.CleanResult r = LogsCleaner.cleanLogs(logsDir, 5);
        System.out.println("[test] keepRecent=5: deleted=" + r.filesDeleted + " freed=" + r.bytesFreed
                + " failures=" + r.failures + " skipped=" + r.filesSkipped);
        // 7 deletable logs total, keep 5 newest → delete 2 oldest
        // Oldest is debugArchive (mtime=500), then archives[0] (mtime=1000)
        check(r.filesDeleted == 2, "should delete 2 oldest logs (keep 5 of 7)");
        check(r.failures == 0, "should have 0 failures");
        check(r.filesSkipped == 5, "should skip 5 non-log files (.lck + README + user .log + user .log.gz + file in user dir)");
        // Active logs must still exist
        check(Files.exists(latestLog), "latest.log must NOT be deleted");
        check(Files.exists(debugLog), "debug.log must NOT be deleted");
        // Non-log files must still exist
        check(Files.exists(lockFile), ".lck file must NOT be deleted");
        check(Files.exists(readmeFile), "README.txt must NOT be deleted");
        // User-placed log-lookalike files and folders must survive
        check(Files.exists(userLog), "user .log file must NOT be deleted");
        check(Files.exists(userGz), "user .log.gz file must NOT be deleted");
        check(Files.isDirectory(userDir), "user folder must NOT be deleted");
        check(Files.exists(userFileInDir), "file inside user folder must NOT be deleted");
        // Newest 5 archives should be kept (archives[1] through archives[5])
        // debugArchive (mtime=500) and archives[0] (mtime=1000) should be deleted
        check(!Files.exists(debugArchive), "oldest debug archive should be deleted");
        check(!Files.exists(archives[0]), "oldest archive should be deleted");
        check(Files.exists(archives[1]), "archive[1] should be KEPT (2nd newest..6th newest kept)");
        check(Files.exists(archives[5]), "newest archive should be KEPT");
        // Verify remaining count
        check(LogsCleaner.countLogFiles(logsDir) == 5, "should have 5 deletable logs remaining");

        // --- Test cleanAllLogs (keepRecent=0) ---
        System.out.println("[test] --- cleanAllLogs test ---");
        LogsCleaner.CleanResult r2 = LogsCleaner.cleanAllLogs(logsDir);
        System.out.println("[test] cleanAll: deleted=" + r2.filesDeleted + " freed=" + r2.bytesFreed
                + " skipped=" + r2.filesSkipped);
        check(r2.filesDeleted == 5, "should delete all 5 remaining archives");
        check(r2.filesSkipped == 5, "should skip 5 non-log files");
        check(Files.exists(latestLog), "latest.log must NOT be deleted");
        check(Files.exists(debugLog), "debug.log must NOT be deleted");
        check(Files.exists(lockFile), ".lck file must NOT be deleted");
        check(Files.exists(readmeFile), "README.txt must NOT be deleted");
        check(Files.exists(userLog), "user .log file must NOT be deleted");
        check(Files.exists(userGz), "user .log.gz file must NOT be deleted");
        check(Files.isDirectory(userDir), "user folder must NOT be deleted");
        check(Files.exists(userFileInDir), "file inside user folder must NOT be deleted");
        check(LogsCleaner.countLogFiles(logsDir) == 0, "should have 0 deletable logs after cleanAll");

        // --- Test missing folder ---
        System.out.println("[test] --- missing folder test ---");
        LogsCleaner.CleanResult r3 = LogsCleaner.cleanLogs(temp.resolve("nope"), 5);
        check(r3.filesDeleted == 0, "missing folder should be a no-op");
        LogsCleaner.CleanResult r4 = LogsCleaner.cleanAllLogs(temp.resolve("nope"));
        check(r4.filesDeleted == 0, "missing folder cleanAll should be a no-op");

        // --- Test keepRecent=0 on empty folder ---
        System.out.println("[test] --- empty folder test ---");
        Path emptyDir = temp.resolve("empty-logs");
        Files.createDirectories(emptyDir);
        LogsCleaner.CleanResult r5 = LogsCleaner.cleanLogs(emptyDir, 5);
        check(r5.filesDeleted == 0, "empty folder should delete 0");

        // --- Test keepRecent > file count ---
        System.out.println("[test] --- keepRecent > count test ---");
        Path logs2 = temp.resolve("logs2");
        Files.createDirectories(logs2);
        Path a1 = logs2.resolve("2024-02-01-1.log.gz");
        Files.write(a1, "log".getBytes(StandardCharsets.UTF_8));
        Path a2 = logs2.resolve("2024-02-02-1.log.gz");
        Files.write(a2, "log".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(a1, FileTime.from(1000L, TimeUnit.SECONDS));
        Files.setLastModifiedTime(a2, FileTime.from(2000L, TimeUnit.SECONDS));
        LogsCleaner.CleanResult r6 = LogsCleaner.cleanLogs(logs2, 10);
        check(r6.filesDeleted == 0, "keepRecent=10 on 2 files should delete 0");
        check(Files.exists(a1), "a1 should be KEPT");
        check(Files.exists(a2), "a2 should be KEPT");

        // Cleanup
        Files.deleteIfExists(latestLog);
        Files.deleteIfExists(debugLog);
        Files.deleteIfExists(lockFile);
        Files.deleteIfExists(readmeFile);
        Files.deleteIfExists(userLog);
        Files.deleteIfExists(userGz);
        Files.deleteIfExists(userFileInDir);
        Files.deleteIfExists(userDir);
        for (int i = 1; i < 6; i++) Files.deleteIfExists(archives[i]);
        Files.deleteIfExists(logsDir);
        Files.deleteIfExists(a1);
        Files.deleteIfExists(a2);
        Files.deleteIfExists(logs2);
        Files.deleteIfExists(emptyDir);
        Files.deleteIfExists(temp);
        System.out.println("[test] LogsCleaner tests passed.");
    }

    // ==================================================================
    // ScreenshotsCleaner tests
    // ==================================================================

    private static void testScreenshotsCleaner() throws IOException {
        System.out.println("=== ScreenshotsCleaner tests ===");
        Path temp = Files.createTempDirectory("screenshots-cleaner-test");
        Path shotsDir = temp.resolve("screenshots");
        Files.createDirectories(shotsDir);

        // --- Create Minecraft-generated screenshot files (should be deleted) ---
        Path[] shots = new Path[6];
        for (int i = 0; i < 6; i++) {
            shots[i] = shotsDir.resolve("2024-01-" + String.format("%02d", i + 1) + "_12.00.00.png");
            Files.write(shots[i], ("screenshot " + i).getBytes(StandardCharsets.UTF_8));
            // Set distinct modification times: shots[0] oldest, shots[5] newest
            Files.setLastModifiedTime(shots[i], FileTime.from(1000L + i, TimeUnit.SECONDS));
        }
        // Same-second duplicate screenshot name (should match and be deleted too)
        Path duplicate = shotsDir.resolve("2024-01-07_12.00.00_1.png");
        Files.write(duplicate, "duplicate screenshot".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(duplicate, FileTime.from(500L, TimeUnit.SECONDS)); // oldest

        // --- Create non-screenshot files (should be skipped) ---
        Path readmeFile = shotsDir.resolve("README.txt");
        Files.write(readmeFile, "not a screenshot".getBytes(StandardCharsets.UTF_8));
        Path userPng = shotsDir.resolve("my-favorite-build.png");
        Files.write(userPng, "user's own image".getBytes(StandardCharsets.UTF_8));
        Path wrongExtension = shotsDir.resolve("2024-01-01_12.00.00.jpg");
        Files.write(wrongExtension, "wrong extension".getBytes(StandardCharsets.UTF_8));
        Path backupFile = shotsDir.resolve("2024-01-01_12.00.00.png.bak");
        Files.write(backupFile, "backup".getBytes(StandardCharsets.UTF_8));
        // User-placed folder must survive cleanup too
        Path userDir = shotsDir.resolve("user-data");
        Files.createDirectories(userDir);
        Path userFileInDir = userDir.resolve("keepme.txt");
        Files.write(userFileInDir, "keep".getBytes(StandardCharsets.UTF_8));

        // --- Test file type checks ---
        System.out.println("[test] --- file type tests ---");
        check(ScreenshotsCleaner.isScreenshotFileName(shots[0]), "normal screenshot should match name pattern");
        check(ScreenshotsCleaner.isScreenshotFileName(duplicate), "same-second duplicate screenshot should match name pattern");
        check(!ScreenshotsCleaner.isScreenshotFileName(userPng), "user png should not match name pattern");
        check(!ScreenshotsCleaner.isScreenshotFileName(wrongExtension), "non-png should not match name pattern");
        check(!ScreenshotsCleaner.isScreenshotFileName(readmeFile), "README.txt should not match name pattern");
        check(ScreenshotsCleaner.isDeletableScreenshot(shots[0]), "normal screenshot should be deletable");
        check(ScreenshotsCleaner.isDeletableScreenshot(duplicate), "same-second duplicate screenshot should be deletable");
        check(!ScreenshotsCleaner.isDeletableScreenshot(userPng), "user png should NOT be deletable");
        check(!ScreenshotsCleaner.isDeletableScreenshot(wrongExtension), "wrong extension should NOT be deletable");
        check(!ScreenshotsCleaner.isDeletableScreenshot(backupFile), "backup file should NOT be deletable");
        check(!ScreenshotsCleaner.isDeletableScreenshot(readmeFile), "README.txt should NOT be deletable");
        check(!ScreenshotsCleaner.isDeletableScreenshot(userDir), "directory should NOT be deletable");
        check(!ScreenshotsCleaner.isDeletableScreenshot(temp.resolve("nope")), "non-existent should not be deletable");

        // --- Test size/count ---
        System.out.println("[test] --- size/count tests ---");
        long shotSize = ScreenshotsCleaner.getScreenshotsSize(shotsDir);
        int shotCount = ScreenshotsCleaner.countScreenshots(shotsDir);
        System.out.println("[test] shotSize=" + shotSize + " shotCount=" + shotCount);
        check(shotCount == 7, "should count 7 deletable screenshot files (6 normal + 1 duplicate)");
        check(shotSize > 0, "screenshot size should be > 0");

        // --- Test cleanScreenshots with keepRecent=5 ---
        System.out.println("[test] --- cleanScreenshots keepRecent=5 test ---");
        ScreenshotsCleaner.CleanResult r = ScreenshotsCleaner.cleanScreenshots(shotsDir, 5);
        System.out.println("[test] keepRecent=5: deleted=" + r.filesDeleted + " freed=" + r.bytesFreed
                + " failures=" + r.failures + " skipped=" + r.filesSkipped);
        // 7 deletable screenshots total, keep 5 newest → delete 2 oldest:
        // duplicate (mtime=500) and shots[0] (mtime=1000)
        check(r.filesDeleted == 2, "should delete 2 oldest screenshots (keep 5 of 7)");
        check(r.failures == 0, "should have 0 failures");
        check(r.filesSkipped == 5, "should skip 5 non-screenshot files (README + user png + wrong ext + backup + file in user dir)");
        check(!Files.exists(duplicate), "oldest duplicate-suffixed screenshot should be deleted");
        check(!Files.exists(shots[0]), "oldest screenshot should be deleted");
        check(Files.exists(shots[1]), "shots[1] should be KEPT");
        check(Files.exists(shots[5]), "newest screenshot should be KEPT");
        check(Files.exists(readmeFile), "README.txt must NOT be deleted");
        check(Files.exists(userPng), "user png must NOT be deleted");
        check(Files.exists(wrongExtension), "wrong extension file must NOT be deleted");
        check(Files.exists(backupFile), "backup file must NOT be deleted");
        check(Files.isDirectory(userDir), "user folder must NOT be deleted");
        check(Files.exists(userFileInDir), "file inside user folder must NOT be deleted");
        check(Files.exists(shotsDir), "screenshots dir must be KEPT");
        check(ScreenshotsCleaner.countScreenshots(shotsDir) == 5, "should have 5 deletable screenshots remaining");

        // --- Test cleanAllScreenshots (keepRecent=0) ---
        System.out.println("[test] --- cleanAllScreenshots test ---");
        ScreenshotsCleaner.CleanResult r2 = ScreenshotsCleaner.cleanAllScreenshots(shotsDir);
        System.out.println("[test] cleanAll: deleted=" + r2.filesDeleted + " freed=" + r2.bytesFreed
                + " skipped=" + r2.filesSkipped);
        check(r2.filesDeleted == 5, "should delete all 5 remaining screenshots");
        check(r2.filesSkipped == 5, "should skip 5 non-screenshot files");
        check(Files.exists(shotsDir), "screenshots dir must be KEPT after cleanAll");
        check(Files.exists(readmeFile), "README.txt must NOT be deleted after cleanAll");
        check(Files.exists(userPng), "user png must NOT be deleted after cleanAll");
        check(Files.exists(wrongExtension), "wrong extension file must NOT be deleted after cleanAll");
        check(Files.exists(backupFile), "backup file must NOT be deleted after cleanAll");
        check(Files.isDirectory(userDir), "user folder must NOT be deleted after cleanAll");
        check(Files.exists(userFileInDir), "file inside user folder must NOT be deleted after cleanAll");
        check(ScreenshotsCleaner.countScreenshots(shotsDir) == 0, "should have 0 screenshots after cleanAll");

        // --- Test missing folder ---
        System.out.println("[test] --- missing folder test ---");
        ScreenshotsCleaner.CleanResult r3 = ScreenshotsCleaner.cleanScreenshots(temp.resolve("nope"), 5);
        check(r3.filesDeleted == 0, "missing folder should be a no-op");
        ScreenshotsCleaner.CleanResult r4 = ScreenshotsCleaner.cleanAllScreenshots(temp.resolve("nope"));
        check(r4.filesDeleted == 0, "missing folder cleanAll should be a no-op");

        // --- Test empty folder ---
        System.out.println("[test] --- empty folder test ---");
        Path emptyDir = temp.resolve("empty-screenshots");
        Files.createDirectories(emptyDir);
        ScreenshotsCleaner.CleanResult r5 = ScreenshotsCleaner.cleanScreenshots(emptyDir, 5);
        check(r5.filesDeleted == 0, "empty folder should delete 0");

        // --- Test keepRecent > file count ---
        System.out.println("[test] --- keepRecent > count test ---");
        Path shots2 = temp.resolve("screenshots2");
        Files.createDirectories(shots2);
        Path a1 = shots2.resolve("2024-02-01_12.00.00.png");
        Files.write(a1, "shot".getBytes(StandardCharsets.UTF_8));
        Path a2 = shots2.resolve("2024-02-02_12.00.00.png");
        Files.write(a2, "shot".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(a1, FileTime.from(1000L, TimeUnit.SECONDS));
        Files.setLastModifiedTime(a2, FileTime.from(2000L, TimeUnit.SECONDS));
        ScreenshotsCleaner.CleanResult r6 = ScreenshotsCleaner.cleanScreenshots(shots2, 10);
        check(r6.filesDeleted == 0, "keepRecent=10 on 2 files should delete 0");
        check(Files.exists(a1), "a1 should be KEPT");
        check(Files.exists(a2), "a2 should be KEPT");

        // Cleanup
        Files.deleteIfExists(readmeFile);
        Files.deleteIfExists(userPng);
        Files.deleteIfExists(wrongExtension);
        Files.deleteIfExists(backupFile);
        Files.deleteIfExists(userFileInDir);
        Files.deleteIfExists(userDir);
        for (int i = 1; i < 6; i++) Files.deleteIfExists(shots[i]);
        Files.deleteIfExists(shotsDir);
        Files.deleteIfExists(a1);
        Files.deleteIfExists(a2);
        Files.deleteIfExists(shots2);
        Files.deleteIfExists(emptyDir);
        Files.deleteIfExists(temp);
        System.out.println("[test] ScreenshotsCleaner tests passed.");
    }

    // ==================================================================
    // ScreenshotsDetector tests
    // ==================================================================

    private static void testScreenshotsDetector() throws IOException {
        System.out.println("=== ScreenshotsDetector tests ===");
        Path temp = Files.createTempDirectory("screenshots-detector-test");
        Path multimc = temp.resolve("MultiMC");
        Path instances = multimc.resolve("instances");
        Files.createDirectories(instances);

        // Instance using the standard .minecraft layout
        Path instA = instances.resolve("A");
        Path shotsA = instA.resolve(".minecraft").resolve("screenshots");
        Files.createDirectories(shotsA);
        Files.write(shotsA.resolve("2024-03-01_10.00.00.png"), "shot".getBytes(StandardCharsets.UTF_8));

        // Instance using the legacy minecraft layout (only a user image, no deletable screenshot)
        Path instB = instances.resolve("B");
        Path shotsB = instB.resolve("minecraft").resolve("screenshots");
        Files.createDirectories(shotsB);
        Files.write(shotsB.resolve("user.png"), "user".getBytes(StandardCharsets.UTF_8));

        // Instance without any screenshots folder (must be skipped)
        Path instC = instances.resolve("C");
        Files.createDirectories(instC);

        List<ScreenshotsDetector.FolderInfo> folders = ScreenshotsDetector.getFolders(multimc.toString());

        ScreenshotsDetector.FolderInfo infoA = folders.stream()
                .filter(f -> f.screenshotsDir.equals(shotsA)).findFirst().orElse(null);
        ScreenshotsDetector.FolderInfo infoB = folders.stream()
                .filter(f -> f.screenshotsDir.equals(shotsB)).findFirst().orElse(null);
        check(infoA != null, "instance A screenshots folder should be detected");
        check(infoA != null && infoA.screenshotCount == 1, "instance A should have 1 deletable screenshot");
        check(infoB != null, "instance B screenshots folder should be detected");
        check(infoB != null && infoB.screenshotCount == 0,
                "instance B should have 0 deletable screenshots (user.png is not Minecraft-generated)");
        check(folders.stream().noneMatch(f -> f.screenshotsDir.startsWith(instC)),
                "instance without a screenshots folder should be skipped");

        List<String> allInstances = ScreenshotsDetector.getInstanceNames(multimc.toString());
        check(allInstances.contains("A") && allInstances.contains("B") && allInstances.contains("C"),
                "all instance folders (including those without screenshots) should be listed for exclusion");

        List<ScreenshotsDetector.FolderInfo> excludedA =
                ScreenshotsDetector.getFolders(multimc.toString(), Set.of("A"));
        check(excludedA.stream().noneMatch(f -> f.screenshotsDir.equals(shotsA)),
                "excluded instance A should be skipped");
        check(excludedA.stream().anyMatch(f -> f.screenshotsDir.equals(shotsB)),
                "non-excluded instance B should still be detected");

        List<ScreenshotsDetector.FolderInfo> excludedCaseInsensitive =
                ScreenshotsDetector.getFolders(multimc.toString(), Set.of("a"));
        check(excludedCaseInsensitive.stream().noneMatch(f -> f.screenshotsDir.equals(shotsA)),
                "excluded instance names should match case-insensitively");

        List<ScreenshotsDetector.FolderInfo> notExcluded =
                ScreenshotsDetector.getFolders(multimc.toString(), Set.of("other"));
        check(notExcluded.stream().anyMatch(f -> f.screenshotsDir.equals(shotsA)),
                "an unrelated exclusion should not hide instance A");

        List<ScreenshotsDetector.FolderInfo> invalid = ScreenshotsDetector.getFolders(temp.resolve("nope").toString());
        check(invalid.stream().noneMatch(f -> f.screenshotsDir.startsWith(temp)),
                "invalid MultiMC path should not add instance folders");

        // Cleanup
        Files.deleteIfExists(shotsA.resolve("2024-03-01_10.00.00.png"));
        Files.deleteIfExists(shotsB.resolve("user.png"));
        Files.deleteIfExists(shotsA);
        Files.deleteIfExists(shotsB);
        Files.deleteIfExists(instA.resolve(".minecraft"));
        Files.deleteIfExists(instB.resolve("minecraft"));
        Files.deleteIfExists(instA);
        Files.deleteIfExists(instB);
        Files.deleteIfExists(instC);
        Files.deleteIfExists(instances);
        Files.deleteIfExists(multimc);
        Files.deleteIfExists(temp);
        System.out.println("[test] ScreenshotsDetector tests passed.");
    }

    // ==================================================================
    // Helpers
    // ==================================================================

    /** Creates a fake SpeedrunIGT record file with a random UUID name and the given size. */
    private static Path writeRecord(Path dir, int size) throws IOException {
        byte[] data = new byte[size];
        String marker = "{\"final_igt\":0,\"final_rta\":0}";
        byte[] mb = marker.getBytes(StandardCharsets.UTF_8);
        int len = Math.min(mb.length, size);
        System.arraycopy(mb, 0, data, 0, len);
        for (int i = len; i < size; i++) {
            data[i] = ' ';
        }
        Path file = dir.resolve(UUID.randomUUID() + ".json");
        Files.write(file, data);
        return file;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("FAILED: " + message);
        }
    }
}
