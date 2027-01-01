package com.localtls;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 启动时后台把历史卡池界面资源（ui/gacha/*.ab）从官方 CDN 的旧 resVersion 拉回来，
 * 落到客户端 Bundles/ui/gacha/ 并向 Bundles/hot_update_list.json 追加清单项，
 * 让客户端能显示已下架的老卡池。全部拉取并校验通过后才改清单；幂等，可断点续传（按文件大小跳过）。
 */
public final class LegacyGachaInstaller {
    private static final String TAG = "LegacyGacha";
    private static final String ASSET_DIR = "legacy_gacha";
    private static final String SENTINEL = ".legacy_gacha_done";
    private static final String CDN_BASE = "https://ak.hycdn.cn/assetbundle/official/Android/assets/";
    private static final String USER_AGENT = "Arknights-AssetSrv/1.0";
    private static final int THREADS = 4;

    private static final AtomicBoolean sStarted = new AtomicBoolean(false);

    public static void install(final Context ctx) {
        try {
            if (ctx == null) {
                return;
            }
            final File ext = ctx.getExternalFilesDir(null);
            if (ext == null) {
                return;
            }
            final File bundles = new File(ext, "Bundles");
            final File manifestFile = new File(bundles, "hot_update_list.json");
            // 首次启动时还没下载资源，等资源就绪后的下一次启动再注入
            if (!manifestFile.isFile()) {
                return;
            }
            final File sentinel = new File(bundles, SENTINEL);
            byte[] sentinelData = readFile(sentinel);
            if (sentinelData != null
                    && new String(sentinelData, StandardCharsets.UTF_8).startsWith("v3 ")) {
                return;
            }
            if (!sStarted.compareAndSet(false, true)) {
                return;
            }
            final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        runOnce(appCtx, bundles, manifestFile, sentinel);
                    } catch (Throwable e) {
                        Log.w(TAG, "run failed: " + e, e);
                    } finally {
                        sStarted.set(false);
                    }
                }
            }, "LegacyGacha");
            t.setDaemon(true);
            t.start();
        } catch (Throwable t) {
            Log.w(TAG, "install failed: " + t, t);
        }
    }

    private static void runOnce(final Context ctx, final File bundles, final File manifestFile, final File sentinel) throws Exception {
        byte[] entriesBytes = readAsset(ctx.getAssets(), ASSET_DIR + "/manifest.json");
        if (entriesBytes == null) {
            Log.w(TAG, "legacy manifest asset missing");
            return;
        }
        final JSONArray entries = new JSONArray(new String(entriesBytes, StandardCharsets.UTF_8));
        final int total = entries.length();
        Log.i(TAG, "start: " + total + " legacy pool bundles");

        final AtomicInteger failures = new AtomicInteger(0);
        final AtomicInteger doneCount = new AtomicInteger(0);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            for (int i = 0; i < total; i++) {
                final JSONObject e = entries.getJSONObject(i);
                pool.submit(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (ensureBundle(bundles, e)) {
                                int n = doneCount.incrementAndGet();
                                if (n % 25 == 0 || n == total) {
                                    Log.i(TAG, "bundles ready " + n + "/" + total);
                                }
                            } else {
                                failures.incrementAndGet();
                                Log.w(TAG, "failed: " + e.optString("name"));
                            }
                        } catch (Throwable t) {
                            failures.incrementAndGet();
                            Log.w(TAG, "failed " + e.optString("name") + ": " + t);
                        }
                    }
                });
            }
            pool.shutdown();
            pool.awaitTermination(30, TimeUnit.MINUTES);
        } finally {
            pool.shutdownNow();
        }
        if (failures.get() > 0) {
            Log.w(TAG, "incomplete: " + failures.get() + " bundle(s) failed, manifest left untouched (will retry next launch)");
            return;
        }

        // 旧版安装器（v1）打过补丁的迁移：先还原原始清单再按新规则（cid 不与 packInfos 冲突、同步已安装列表）重打
        if (sentinel.isFile()) {
            byte[] sd = readFile(sentinel);
            String st = sd == null ? "" : new String(sd, StandardCharsets.UTF_8);
            if (!st.startsWith("v2 ") && !st.startsWith("v3 ")) {
                File restore = new File(manifestFile.getParentFile(), "hot_update_list.json.orig");
                byte[] orig = readFile(restore);
                if (orig != null && orig.length > 0 && writeFileSync(manifestFile, orig)) {
                    sentinel.delete();
                    Log.i(TAG, "migrated from v1: restored hot_update_list.json from backup");
                }
            }
        }

        // 先备份一次原始清单（仅首次），再追加条目
        File backup = new File(manifestFile.getParentFile(), "hot_update_list.json.orig");
        if (!backup.isFile()) {
            byte[] orig = readFile(manifestFile);
            if (orig != null) {
                writeFileSync(backup, orig);
            }
        }

        byte[] manifestRaw = readFile(manifestFile);
        if (manifestRaw == null) {
            Log.w(TAG, "manifest unreadable");
            return;
        }
        JSONObject root = new JSONObject(new String(manifestRaw, StandardCharsets.UTF_8));
        JSONArray abInfos = root.getJSONArray("abInfos");
        Map<String, JSONObject> have = new HashMap<>();
        long maxCid = 0;
        for (int i = 0; i < abInfos.length(); i++) {
            JSONObject a = abInfos.optJSONObject(i);
            if (a == null) {
                continue;
            }
            have.put(a.optString("name", ""), a);
            long cid = a.optLong("cid", 0);
            if (cid > maxCid) {
                maxCid = cid;
            }
        }
        // cid 在 abInfos 与 packInfos 之间全局唯一，新条目必须排在两者最大值之后
        JSONArray packInfos = root.optJSONArray("packInfos");
        if (packInfos != null) {
            for (int i = 0; i < packInfos.length(); i++) {
                JSONObject p = packInfos.optJSONObject(i);
                if (p != null) {
                    long cid = p.optLong("cid", 0);
                    if (cid > maxCid) {
                        maxCid = cid;
                    }
                }
            }
        }
        int added = 0;
        long nextCid = maxCid + 1;
        java.util.List<JSONObject> legacyEntries = new java.util.ArrayList<>();
        for (int i = 0; i < total; i++) {
            JSONObject e = entries.getJSONObject(i);
            String name = e.getString("name");
            JSONObject exist = have.get(name);
            if (exist != null) {
                legacyEntries.add(exist);
                continue;
            }
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("hash", e.getString("hash"));
            o.put("md5", e.getString("md5"));
            o.put("totalSize", e.getLong("totalSize"));
            o.put("abSize", e.getLong("abSize"));
            o.put("cid", nextCid++);
            abInfos.put(o);
            have.put(name, o);
            legacyEntries.add(o);
            added++;
        }
        if (added > 0) {
            if (!writeFileSync(manifestFile, root.toString().getBytes(StandardCharsets.UTF_8))) {
                Log.w(TAG, "manifest write failed");
                return;
            }
        }
        Log.i(TAG, "manifest patched, added " + added + " entries, cidEnd=" + (nextCid - 1));

        // 客户端启动时用 Bundles/persistent_res_list.json 记录"已安装的常驻资源"，
        // 清单里有而未在该列表的条目会被当成待下载文件去 CDN 拉（旧版本路径必然 404 → 错误 205）。
        // 这些 .ab 已经由本安装器校验后落盘，所以同时把它们登记进已安装列表。
        patchPersistentList(manifestFile.getParentFile(), legacyEntries);

        // 清掉客户端基于旧状态生成的缓存副本，强制它从 Bundles 下的状态重新计算
        File resCache = new File(manifestFile.getParentFile(), "res_cache");
        new File(resCache, "hot_update_list.json").delete();
        new File(resCache, "persistent_res_list.json").delete();

        String idxMd5 = applyIndexPatch(ctx, manifestFile.getParentFile());

        writeFileSync(sentinel, ("v3 entries=" + total + " added=" + added + " cidEnd=" + (nextCid - 1) + " idx=" + idxMd5 + " ts=" + (System.currentTimeMillis() / 1000L) + "\n").getBytes(StandardCharsets.UTF_8));
        Log.i(TAG, "done: manifest patched, added " + added + " entries");
    }

    /**
     * 资源索引 Bundles/bce5e3eb57fef9d3d7cf4bb413231f8f.idx 是客户端 BundleManager 查找 bundle 的唯一来源。
     * 随 APK 携带一份在原版索引基础上追加了 213 个历史卡池 bundle/asset 条目的重建版（签名校验由原生层 lgshim 绕过），
     * 这里把它落盘，并同步更新两份清单中该索引条目的 md5 / 大小。
     */
    private static String applyIndexPatch(Context ctx, File bundles) {
        final String idxName = "bce5e3eb57fef9d3d7cf4bb413231f8f.idx";
        try {
            byte[] idxData = readAsset(ctx.getAssets(), ASSET_DIR + "/index.idx");
            if (idxData == null || idxData.length < 0x100) {
                Log.w(TAG, "embedded index.idx missing");
                return "";
            }
            String md5 = md5Hex(idxData);
            File target = new File(bundles, idxName);
            boolean needWrite = true;
            if (target.isFile()) {
                byte[] cur = readFile(target);
                if (cur != null && md5Hex(cur).equals(md5)) {
                    needWrite = false;
                }
            }
            if (needWrite) {
                if (!writeFileSync(target, idxData)) {
                    Log.w(TAG, "index write failed");
                    return "";
                }
                Log.i(TAG, "index patched: " + idxData.length + " bytes md5=" + md5);
            } else {
                Log.i(TAG, "index already patched md5=" + md5);
            }
            updateIndexMeta(new File(bundles, "hot_update_list.json"), idxName, md5, idxData.length);
            updateIndexMeta(new File(bundles, "persistent_res_list.json"), idxName, md5, idxData.length);
            File resCache = new File(bundles, "res_cache");
            new File(resCache, "hot_update_list.json").delete();
            new File(resCache, "persistent_res_list.json").delete();
            return md5;
        } catch (Throwable t) {
            Log.w(TAG, "index patch failed: " + t, t);
            return "";
        }
    }

    private static void updateIndexMeta(File jsonFile, String idxName, String md5, long size) {
        byte[] raw = readFile(jsonFile);
        if (raw == null) {
            return;
        }
        try {
            JSONObject root = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            JSONArray list = root.optJSONArray("abInfos");
            if (list == null) {
                return;
            }
            boolean changed = false;
            for (int i = 0; i < list.length(); i++) {
                JSONObject a = list.optJSONObject(i);
                if (a == null || !idxName.equals(a.optString("name", ""))) {
                    continue;
                }
                if (!md5.equals(a.optString("md5", "")) || a.optLong("abSize", -1) != size) {
                    a.put("md5", md5);
                    a.put("totalSize", size);
                    a.put("abSize", size);
                    changed = true;
                }
            }
            if (changed) {
                if (writeFileSync(jsonFile, root.toString().getBytes(StandardCharsets.UTF_8))) {
                    Log.i(TAG, "index meta updated in " + jsonFile.getName());
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "index meta update failed " + jsonFile.getName() + ": " + t);
        }
    }

    private static String md5Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : d) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static void patchPersistentList(File bundles, java.util.List<JSONObject> legacyEntries) {
        File pfile = new File(bundles, "persistent_res_list.json");
        byte[] raw = readFile(pfile);
        if (raw == null) {
            return;
        }
        try {
            JSONObject root = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            JSONArray list = root.optJSONArray("abInfos");
            if (list == null) {
                list = new JSONArray();
                root.put("abInfos", list);
            }
            Map<String, Boolean> names = new HashMap<>();
            for (int i = 0; i < list.length(); i++) {
                JSONObject a = list.optJSONObject(i);
                if (a != null) {
                    names.put(a.optString("name", ""), Boolean.TRUE);
                }
            }
            int added = 0;
            for (JSONObject e : legacyEntries) {
                String name = e.optString("name", "");
                if (name.isEmpty() || names.containsKey(name)) {
                    continue;
                }
                JSONObject o = new JSONObject();
                o.put("name", name);
                o.put("hash", e.optString("hash", ""));
                o.put("md5", e.optString("md5", ""));
                o.put("totalSize", e.optLong("totalSize", 0));
                o.put("abSize", e.optLong("abSize", 0));
                o.put("cid", e.optLong("cid", 0));
                list.put(o);
                names.put(name, Boolean.TRUE);
                added++;
            }
            if (added > 0) {
                File pbackup = new File(bundles, "persistent_res_list.json.orig");
                if (!pbackup.isFile()) {
                    writeFileSync(pbackup, raw);
                }
                if (writeFileSync(pfile, root.toString().getBytes(StandardCharsets.UTF_8))) {
                    Log.i(TAG, "persistent_res_list patched, added " + added + " entries");
                } else {
                    Log.w(TAG, "persistent_res_list write failed");
                }
            } else {
                Log.i(TAG, "persistent_res_list already contains legacy entries");
            }
        } catch (Throwable t) {
            Log.w(TAG, "persistent_res_list patch failed: " + t, t);
        }
    }

    /** 确保单个 bundle 存在且校验通过；返回 true 表示已就绪。 */
    private static boolean ensureBundle(File bundles, JSONObject e) throws Exception {
        String name = e.getString("name");
        long size = e.getLong("abSize");
        String md5 = e.getString("md5");
        File target = safeTarget(bundles, name);
        if (target == null) {
            return false;
        }
        if (target.isFile() && target.length() == size) {
            return true;
        }
        String src = e.getString("src");
        String url = CDN_BASE + src;
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            return false;
        }
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (downloadAndExtract(url, name, target, size, md5)) {
                return true;
            }
            try {
                Thread.sleep(400L * attempt);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private static boolean downloadAndExtract(String url, String entryName, File target, long size, String md5) {
        HttpURLConnection conn = null;
        ZipInputStream zis = null;
        File tmp = new File(target.getParentFile(), target.getName() + ".lgpart." + android.os.Process.myPid());
        FileOutputStream out = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            int code = conn.getResponseCode();
            if (code != 200) {
                Log.w(TAG, "http " + code + " " + url);
                return false;
            }
            zis = new ZipInputStream(conn.getInputStream());
            ZipEntry ze = zis.getNextEntry();
            // 旧版 .dat 是单条目 zip，条目名应与逻辑名一致；不一致时也接受第一个条目
            if (ze == null) {
                return false;
            }
            MessageDigest md = MessageDigest.getInstance("MD5");
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            long got = 0;
            int n;
            while ((n = zis.read(buf)) > 0) {
                out.write(buf, 0, n);
                md.update(buf, 0, n);
                got += n;
            }
            out.flush();
            out.getFD().sync();
            out.close();
            out = null;
            zis.close();
            zis = null;
            if (got != size) {
                Log.w(TAG, "size mismatch " + entryName + " got=" + got + " want=" + size);
                tmp.delete();
                return false;
            }
            StringBuilder sb = new StringBuilder(32);
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b & 0xff));
            }
            if (!sb.toString().equalsIgnoreCase(md5)) {
                Log.w(TAG, "md5 mismatch " + entryName);
                tmp.delete();
                return false;
            }
            if (target.exists() && !target.delete()) {
                // 尽量覆盖
            }
            if (!tmp.renameTo(target)) {
                // rename 失败直接写目标
                FileInputStream in = new FileInputStream(tmp);
                FileOutputStream fo = new FileOutputStream(target);
                while ((n = in.read(buf)) > 0) {
                    fo.write(buf, 0, n);
                }
                fo.close();
                in.close();
                tmp.delete();
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "download error " + entryName + ": " + t);
            tmp.delete();
            return false;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            if (zis != null) {
                try {
                    zis.close();
                } catch (IOException ignored) {
                }
            }
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static File safeTarget(File bundles, String name) {
        if (name == null || !name.startsWith("ui/gacha/") || name.contains("..") || name.contains("\\")) {
            return null;
        }
        return new File(bundles, name);
    }

    private static byte[] readAsset(AssetManager am, String path) {
        InputStream in = null;
        try {
            in = am.open(path);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static byte[] readFile(File f) {
        if (f == null || !f.isFile()) {
            return null;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static boolean writeFileSync(File f, byte[] data) {
        FileOutputStream out = null;
        File tmp = new File(f.getParentFile(), f.getName() + ".lg.tmp." + android.os.Process.myPid());
        try {
            out = new FileOutputStream(tmp);
            out.write(data);
            out.flush();
            out.getFD().sync();
            out.close();
            out = null;
            if (f.exists()) {
                f.delete();
            }
            if (tmp.renameTo(f)) {
                return true;
            }
            out = new FileOutputStream(f);
            out.write(data);
            out.flush();
            out.close();
            out = null;
            tmp.delete();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "write failed " + f + ": " + t);
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            return false;
        }
    }
}
