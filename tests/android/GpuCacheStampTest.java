// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class GpuCacheStampTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static File makeTempDir() throws IOException {
        File f = File.createTempFile("gpu-cache-stamp-test-", "");
        if (!f.delete() || !f.mkdirs()) throw new IOException("mkdir " + f);
        return f;
    }

    private static void writeBytes(File f, byte[] data) throws IOException {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
    }

    private static void deleteAll(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) {
            for (File child : list) deleteAll(child);
        }
        f.delete();
    }

    public static void main(String[] args) throws Exception {
        File root = makeTempDir();
        try {
            File binA = new File(root, "libgpuhost.so");
            File binB = new File(root, "libreims_vgpu.so");
            writeBytes(binA, "host-v1".getBytes(StandardCharsets.UTF_8));
            writeBytes(binB, "vgpu-v1".getBytes(StandardCharsets.UTF_8));

            File gpuDir = new File(root, "gpu");
            File rtCache = new File(gpuDir, ".cache/reims-vgpu-rt/sub/pipeline.bin");
            File mesaCache = new File(gpuDir, ".cache/mesa/idx/shader.bin");
            File keepFile = new File(gpuDir, "keep-me.txt");
            writeBytes(rtCache, new byte[]{1, 2, 3});
            writeBytes(mesaCache, new byte[]{4, 5, 6});
            writeBytes(keepFile, new byte[]{7, 8, 9});

            String stamp1 = GpuCacheStamp.buildStamp(1000L, "os-build-1", binA, binB, null);
            check(stamp1.equals(GpuCacheStamp.buildStamp(1000L, "os-build-1", binA, binB, null)),
                    "buildStamp must be deterministic");

            // First boot without .stamp invalidates stale caches and creates .stamp.
            check(GpuCacheStamp.invalidateIfStale(gpuDir, stamp1),
                    "first run must invalidate missing stamp");
            check(!new File(gpuDir, ".cache/reims-vgpu-rt").exists(),
                    "reims-vgpu-rt cache must be deleted on mismatch");
            check(!new File(gpuDir, ".cache/mesa").exists(),
                    "mesa cache must be deleted on mismatch");
            check(keepFile.isFile(), "unrelated files in gpu dir must stay");
            check(new File(gpuDir, ".cache/.stamp").isFile(), ".stamp must be written");

            // Populate fresh caches; matching stamp must preserve them.
            writeBytes(rtCache, new byte[]{10});
            writeBytes(mesaCache, new byte[]{20});
            check(!GpuCacheStamp.invalidateIfStale(gpuDir, stamp1),
                    "matching stamp must keep existing caches");
            check(rtCache.isFile() && mesaCache.isFile(),
                    "matching stamp must preserve cache files");

            // Changing APK install time or file mtime without changing binary contents must preserve caches.
            binB.setLastModified(binB.lastModified() + 60_000L);
            String stampSameContent = GpuCacheStamp.buildStamp(9999L, "os-build-1", binA, binB, null);
            check(stamp1.equals(stampSameContent),
                    "APK update timestamp or mtime change alone must not invalidate shader caches");
            check(!GpuCacheStamp.invalidateIfStale(gpuDir, stampSameContent),
                    "unchanged GPU library contents must preserve caches across APK updates");

            // Changing binary contents or OS/driver identity must wipe caches again.
            writeBytes(binB, "vgpu-v2-updated".getBytes(StandardCharsets.UTF_8));
            String stamp2 = GpuCacheStamp.buildStamp(1000L, "os-build-1", binA, binB, null);
            check(!stamp1.equals(stamp2), "updated library contents must change stamp");
            check(GpuCacheStamp.invalidateIfStale(gpuDir, stamp2),
                    "updated stamp must invalidate stale caches");
            check(!rtCache.exists() && !mesaCache.exists(),
                    "updated stamp must remove both caches");
            check(!GpuCacheStamp.invalidateIfStale(gpuDir, stamp2),
                    "second check with updated stamp must keep clean state");

            System.out.println("GpuCacheStampTest passed");
        } finally {
            deleteAll(root);
        }
    }
}
