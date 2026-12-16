// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Tracks the active APK, OS build, GPU libraries and Metal bundle against the on-disk
 * reims-vgpu / metal2vulkan and Mesa caches so driver or app upgrades never reuse stale
 * pipeline/shader caches across cold boots.
 */
final class GpuCacheStamp {
    private GpuCacheStamp() { }

    static String buildStamp(long apkLastUpdate, String osBuild, File... files) {
        StringBuilder sb = new StringBuilder();
        sb.append(apkLastUpdate).append('|').append(osBuild != null ? osBuild : "");
        if (files != null) {
            for (File f : files) {
                if (f != null && f.exists()) {
                    sb.append('|').append(f.length()).append(':').append(f.lastModified());
                } else {
                    sb.append("|0:0");
                }
            }
        }
        return sb.toString();
    }

    static boolean invalidateIfStale(File gpuDir, String stamp) {
        if (gpuDir == null || stamp == null) return false;
        File cacheDir = new File(gpuDir, ".cache");
        File stampFile = new File(cacheDir, ".stamp");
        String prev = readUtf8(stampFile);
        if (stamp.equals(prev)) return false;

        deleteTree(new File(cacheDir, "reims-vgpu-rt"));
        deleteTree(new File(cacheDir, "mesa"));

        cacheDir.mkdirs();
        writeUtf8Atomic(cacheDir, stampFile, stamp);
        return true;
    }

    private static String readUtf8(File file) {
        if (!file.isFile()) return null;
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (out.size() + n > 8192) return null;
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return null;
        }
    }

    private static void writeUtf8Atomic(File dir, File dst, String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        File tmp = new File(dir, dst.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        } catch (IOException ignored) {
            tmp.delete();
            writeDirect(dst, data);
            return;
        }
        if (tmp.renameTo(dst)) return;
        dst.delete();
        if (tmp.renameTo(dst)) return;
        tmp.delete();
        writeDirect(dst, data);
    }

    private static void writeDirect(File dst, byte[] data) {
        try (FileOutputStream out = new FileOutputStream(dst)) {
            out.write(data);
        } catch (IOException ignored) {
        }
    }

    private static void deleteTree(File path) {
        if (path == null || !path.exists()) return;
        File[] children = path.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        path.delete();
    }
}
