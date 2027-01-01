package com.hypergryph.arknights;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.file.IOTools;
import com.hypergryph.arknights.core.pojo.Account;
import com.hypergryph.arknights.core.work.processArray;
import com.hypergryph.arknights.game.activity;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletResponse;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 内嵌在服务端里的 Web GM 控制台。
 *
 * <p>页面本体是 classpath 下的 {@code /gm/index.html}（application.properties 关掉了静态资源映射，
 * 所以由这里手动输出）；数据接口都在 {@code /gm/api/*} 下，沿用 GMKey 头鉴权。
 * 前端与页面同源，默认用 {@code http://<本机>:10029/gm} 访问。
 */
@RestController
@RequestMapping({"/gm"})
public class GmWeb {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,80}");
    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");

    private static volatile JSONObject gachaTableCache;
    private static volatile long gachaTableCacheTs = -1L;

    public GmWeb() {
    }

    // ------------------------------------------------------------------ 页面

    @GetMapping(value = {"", "/"}, produces = "text/html;charset=UTF-8")
    public void page(HttpServletResponse response) {
        try (InputStream in = new ClassPathResource("gm/index.html").getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            byte[] data = bos.toByteArray();
            response.setStatus(200);
            response.setContentType("text/html;charset=UTF-8");
            response.setContentLength(data.length);
            try (OutputStream out = response.getOutputStream()) {
                out.write(data);
            }
        } catch (Exception e) {
            LOGGER.error("读取 gm/index.html 失败", e);
            response.setStatus(500);
            try {
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("Web GM 页面资源缺失: " + e.getMessage());
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ 鉴权 / 基础工具

    private static boolean authed(String key) {
        JSONObject cfg = ArknightsApplication.serverConfig;
        JSONObject server = cfg == null ? null : cfg.getJSONObject("server");
        String want = server == null ? null : server.getString("GMKey");
        return want != null && !want.isEmpty() && want.equals(key);
    }

    private static JSONObject fail(int code, String msg) {
        JSONObject o = new JSONObject(true);
        o.put("code", code);
        o.put("msg", msg);
        return o;
    }

    private static JSONObject ok() {
        JSONObject o = new JSONObject(true);
        o.put("code", 200);
        return o;
    }

    private static String dataDir() {
        return System.getProperty("user.dir") + "/data";
    }

    private static String configPath() {
        return System.getProperty("user.dir") + "/config.json";
    }

    private static int tierToInt(String tier) {
        if (tier == null) {
            return 0;
        }
        int idx = tier.lastIndexOf('_');
        try {
            return Integer.parseInt(idx >= 0 ? tier.substring(idx + 1) : tier);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String stripTags(String s) {
        return s == null ? null : HTML_TAG.matcher(s).replaceAll("").trim();
    }

    private static synchronized JSONObject updateConfig(java.util.function.Consumer<JSONObject> mutator) {
        JSONObject cfg = IOTools.ReadJsonFile(configPath());
        if (cfg == null) {
            throw new IllegalStateException("config.json 读取失败");
        }
        mutator.accept(cfg);
        IOTools.SaveJsonFile(configPath(), cfg);
        ArknightsApplication.reloadServerConfig();
        return ArknightsApplication.serverConfig;
    }

    // ------------------------------------------------------------------ 概览

    @GetMapping("/api/overview")
    public JSONObject overview(@RequestHeader(value = "GMKey", required = false) String key) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        JSONObject cfg = ArknightsApplication.serverConfig;
        JSONObject server = cfg.getJSONObject("server");
        JSONObject out = ok();

        JSONObject srv = new JSONObject(true);
        srv.put("url", server.getString("url"));
        srv.put("ip", server.getString("ip"));
        srv.put("http", server.getString("http"));
        srv.put("https", server.getString("https"));
        srv.put("enableServer", server.getBooleanValue("enableServer"));
        srv.put("autochess", server.getJSONObject("autochess"));
        out.put("server", srv);
        out.put("time", timeInfo());
        JSONObject gachaCfg = gachaConfigJson();
        out.put("gachaConfig", gachaCfg);
        out.put("version", cfg.getJSONObject("version"));
        out.put("assetsRedirect", cfg.getJSONObject("assets") != null
                && cfg.getJSONObject("assets").getBooleanValue("enableRedirect"));

        long now = ArknightsApplication.getTimestamp();
        JSONArray pools = gachaPoolRows(now, "");
        int poolsOpen = 0;
        for (int i = 0; i < pools.size(); i++) {
            if (pools.getJSONObject(i).getBooleanValue("open")) {
                poolsOpen++;
            }
        }
        JSONArray acts = activityRows(now, "");
        int actsOpen = 0;
        for (int i = 0; i < acts.size(); i++) {
            if (acts.getJSONObject(i).getBooleanValue("open")) {
                actsOpen++;
            }
        }

        JSONObject counts = new JSONObject(true);
        counts.put("accounts", countRows("SELECT COUNT(*) FROM account"));
        counts.put("mails", countRows("SELECT COUNT(*) FROM mail"));
        counts.put("items", ArknightsApplication.itemTable == null ? 0 : ArknightsApplication.itemTable.size());
        counts.put("characters", ArknightsApplication.characterJson == null ? 0 : ArknightsApplication.characterJson.size());
        counts.put("stages", ArknightsApplication.stageTable == null ? 0 : ArknightsApplication.stageTable.size());
        counts.put("gachaTotal", pools.size());
        counts.put("gachaOpen", poolsOpen);
        counts.put("activityTotal", acts.size());
        counts.put("activityOpen", actsOpen);
        out.put("counts", counts);
        return out;
    }

    private static long countRows(String sql) {
        try {
            Long c = ArknightsApplication.jdbcTemplate.queryForObject(sql, Long.class);
            return c == null ? 0L : c;
        } catch (Exception e) {
            return 0L;
        }
    }

    // ------------------------------------------------------------------ 时间

    private static JSONObject timeInfo() {
        long now = ArknightsApplication.getTimestamp();
        long sys = System.currentTimeMillis() / 1000L;
        JSONObject cfg = ArknightsApplication.serverConfig;
        String raw = "-1";
        JSONObject timer = cfg == null ? null : cfg.getJSONObject("timer");
        if (timer != null) {
            String t = timer.getString("set_server_time");
            if (t != null) {
                raw = t;
            }
        }
        String trimmed = raw.trim();
        boolean fake = !("-1".equals(trimmed) || trimmed.isEmpty()) && Math.abs(now - sys) > 2;
        JSONObject o = new JSONObject(true);
        o.put("serverTime", now);
        o.put("systemTime", sys);
        o.put("raw", raw);
        o.put("fake", fake);
        return o;
    }

    @GetMapping("/api/time")
    public JSONObject getTime(@RequestHeader(value = "GMKey", required = false) String key) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        JSONObject out = ok();
        out.put("time", timeInfo());
        return out;
    }

    @PostMapping("/api/time")
    public JSONObject setTime(@RequestHeader(value = "GMKey", required = false) String key,
                              @RequestBody(required = false) JSONObject body) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        if (body == null || !body.containsKey("value")) {
            return fail(400, "缺少 value（-1 表示恢复真实时间，或 unix 秒/毫秒时间戳）");
        }
        String value = String.valueOf(body.get("value")).trim();
        String normalized;
        if ("-1".equals(value)) {
            normalized = "-1";
        } else {
            try {
                long ts = Long.parseLong(value);
                if (ts <= 0) {
                    return fail(400, "时间戳必须为正数");
                }
                normalized = String.valueOf(ts);
            } catch (NumberFormatException e) {
                return fail(400, "只能填 -1 或纯数字时间戳（秒/毫秒）");
            }
        }
        try {
            updateConfig(cfg -> {
                JSONObject timer = cfg.getJSONObject("timer");
                if (timer == null) {
                    timer = new JSONObject(true);
                    cfg.put("timer", timer);
                }
                timer.put("set_server_time", normalized);
            });
        } catch (Exception e) {
            LOGGER.error("设置服务器时间失败", e);
            return fail(500, "写入配置失败: " + e.getMessage());
        }
        JSONObject out = ok();
        out.put("time", timeInfo());
        return out;
    }

    // ------------------------------------------------------------------ 卡池配置

    private static JSONObject gachaConfigJson() {
        JSONObject g = ArknightsApplication.serverConfig.getJSONObject("gacha");
        JSONObject o = new JSONObject(true);
        int single = 150;
        int d1 = 150;
        int d2 = 300;
        Object f6 = null;
        if (g != null) {
            int v = g.getIntValue("singleUpCnt");
            if (v > 0) {
                single = v;
            }
            v = g.getIntValue("doubleUpCnt1");
            if (v > 0) {
                d1 = v;
            }
            v = g.getIntValue("doubleUpCnt2");
            if (v > 0) {
                d2 = v;
            }
            Object raw = g.get("force6StarPercent");
            if (raw != null) {
                try {
                    double p = Double.parseDouble(String.valueOf(raw));
                    if (p > 0 && p <= 100) {
                        f6 = p;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        o.put("singleUpCnt", single);
        o.put("doubleUpCnt1", d1);
        o.put("doubleUpCnt2", d2);
        o.put("force6StarPercent", f6);
        return o;
    }

    @GetMapping("/api/gacha/config")
    public JSONObject getGachaConfig(@RequestHeader(value = "GMKey", required = false) String key) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        JSONObject out = ok();
        out.put("gachaConfig", gachaConfigJson());
        return out;
    }

    @PostMapping("/api/gacha/config")
    public JSONObject setGachaConfig(@RequestHeader(value = "GMKey", required = false) String key,
                                     @RequestBody(required = false) JSONObject body) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        if (body == null) {
            return fail(400, "缺少请求体");
        }
        JSONObject cur = gachaConfigJson();
        int single = cur.getIntValue("singleUpCnt");
        int d1 = cur.getIntValue("doubleUpCnt1");
        int d2 = cur.getIntValue("doubleUpCnt2");
        Object f6 = cur.get("force6StarPercent");

        try {
            if (body.containsKey("singleUpCnt")) {
                single = parseIntStrict(body.get("singleUpCnt"), "singleUpCnt");
            }
            if (body.containsKey("doubleUpCnt1")) {
                d1 = parseIntStrict(body.get("doubleUpCnt1"), "doubleUpCnt1");
            }
            if (body.containsKey("doubleUpCnt2")) {
                d2 = parseIntStrict(body.get("doubleUpCnt2"), "doubleUpCnt2");
            }
            if (body.containsKey("force6StarPercent")) {
                Object raw = body.get("force6StarPercent");
                if (raw == null || String.valueOf(raw).trim().isEmpty()) {
                    f6 = null;
                } else {
                    double p = Double.parseDouble(String.valueOf(raw).trim());
                    if (Double.isNaN(p) || p < 0 || p > 100) {
                        return fail(400, "强制六星率需在 0–100 之间（留空为关闭）");
                    }
                    f6 = p <= 0 ? null : p;
                }
            }
        } catch (IllegalArgumentException e) {
            return fail(400, e.getMessage());
        }
        if (single < 1 || single > 100000 || d1 < 1 || d1 > 100000 || d2 < 1 || d2 > 100000) {
            return fail(400, "保底次数需在 1–100000 之间");
        }

        final int fs = single;
        final int fd1 = d1;
        final int fd2 = d2;
        final Object ff6 = f6;
        try {
            updateConfig(cfg -> {
                JSONObject g = cfg.getJSONObject("gacha");
                if (g == null) {
                    g = new JSONObject(true);
                    cfg.put("gacha", g);
                }
                g.put("singleUpCnt", fs);
                g.put("doubleUpCnt1", fd1);
                g.put("doubleUpCnt2", fd2);
                g.put("force6StarPercent", ff6);
            });
        } catch (Exception e) {
            LOGGER.error("保存抽卡配置失败", e);
            return fail(500, "写入配置失败: " + e.getMessage());
        }
        JSONObject out = ok();
        out.put("gachaConfig", gachaConfigJson());
        return out;
    }

    private static int parseIntStrict(Object raw, String field) {
        try {
            long v = Long.parseLong(String.valueOf(raw).trim());
            if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) {
                throw new NumberFormatException();
            }
            return (int) v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " 必须是整数");
        }
    }

    // ------------------------------------------------------------------ 账号

    @GetMapping("/api/accounts")
    public JSONObject accounts(@RequestHeader(value = "GMKey", required = false) String key,
                               @RequestParam(value = "q", required = false, defaultValue = "") String q) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        int limit = 100;
        String like = "%" + q.trim() + "%";
        String sql = "SELECT uid, phone, ban, "
                + "COALESCE(JSON_UNQUOTE(JSON_EXTRACT(`user`,'$.status.nickName')),'') AS nickName, "
                + "COALESCE(JSON_EXTRACT(`user`,'$.status.level'),0) AS level, "
                + "COALESCE(JSON_EXTRACT(`user`,'$.status.diamondShard'),0) AS diamondShard, "
                + "COALESCE(JSON_EXTRACT(`user`,'$.status.androidDiamond'),0) AS androidDiamond, "
                + "COALESCE(JSON_EXTRACT(`user`,'$.status.gold'),0) AS gold, "
                + "CASE WHEN JSON_EXTRACT(`user`,'$.status') IS NULL THEN 0 ELSE 1 END AS initialized "
                + "FROM account ";
        List<Map<String, Object>> rows;
        if (q.trim().isEmpty()) {
            rows = ArknightsApplication.jdbcTemplate.queryForList(sql + "ORDER BY uid ASC LIMIT " + limit);
        } else {
            rows = ArknightsApplication.jdbcTemplate.queryForList(
                    sql + "WHERE CAST(uid AS CHAR) LIKE ? OR phone LIKE ? "
                            + "OR COALESCE(JSON_UNQUOTE(JSON_EXTRACT(`user`,'$.status.nickName')),'') LIKE ? "
                            + "ORDER BY uid ASC LIMIT " + limit,
                    like, like, like);
        }
        JSONArray list = new JSONArray();
        for (Map<String, Object> r : rows) {
            JSONObject a = new JSONObject(true);
            a.put("uid", toLong(r.get("uid")));
            a.put("phone", r.get("phone") == null ? "" : String.valueOf(r.get("phone")));
            a.put("ban", toLong(r.get("ban")));
            a.put("nickName", r.get("nickName") == null ? "" : String.valueOf(r.get("nickName")));
            a.put("level", toLong(r.get("level")));
            a.put("diamondShard", toLong(r.get("diamondShard")));
            a.put("androidDiamond", toLong(r.get("androidDiamond")));
            a.put("gold", toLong(r.get("gold")));
            a.put("initialized", toLong(r.get("initialized")) == 1L);
            list.add(a);
        }
        JSONObject out = ok();
        out.put("accounts", list);
        out.put("total", list.size());
        return out;
    }

    private static long toLong(Object o) {
        if (o == null) {
            return 0L;
        }
        if (o instanceof Number) {
            return ((Number) o).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    @GetMapping("/api/account")
    public JSONObject account(@RequestHeader(value = "GMKey", required = false) String key,
                              @RequestParam("uid") long uid) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        List<Account> accounts = userDao.queryAccountByUid(uid);
        if (accounts.size() != 1) {
            return fail(404, "找不到账号 " + uid);
        }
        Account acc = accounts.get(0);
        JSONObject user = parseUser(acc);
        boolean initialized = user != null && user.getJSONObject("status") != null;
        JSONObject out = ok();
        out.put("uid", acc.getUid());
        out.put("phone", acc.getPhone() == null ? "" : acc.getPhone());
        out.put("ban", acc.getBan());
        out.put("initialized", initialized);
        JSONObject status = initialized ? user.getJSONObject("status") : new JSONObject(true);
        out.put("nickName", status.getString("nickName") == null ? "" : status.getString("nickName"));
        out.put("nickNumber", status.getString("nickNumber") == null ? "" : status.getString("nickNumber"));
        out.put("level", status.getIntValue("level"));
        out.put("exp", status.getIntValue("exp"));
        out.put("resources", resourcesFrom(status));
        JSONArray chars = ownedChars(user);
        out.put("chars", chars);
        out.put("charCount", chars.size());
        int skinCount = 0;
        int stageCount = 0;
        if (initialized) {
            JSONObject skin = user.getJSONObject("skin");
            if (skin != null && skin.getJSONObject("characterSkins") != null) {
                skinCount = skin.getJSONObject("characterSkins").size();
            }
            JSONObject dungeon = user.getJSONObject("dungeon");
            if (dungeon != null && dungeon.getJSONObject("stages") != null) {
                stageCount = dungeon.getJSONObject("stages").size();
            }
        }
        out.put("skinCount", skinCount);
        out.put("stageCount", stageCount);
        return out;
    }

    private static JSONObject parseUser(Account acc) {
        try {
            return JSON.parseObject(acc.getUser());
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONObject resourcesFrom(JSONObject status) {
        JSONObject r = new JSONObject(true);
        r.put("diamondShard", status.getIntValue("diamondShard"));
        r.put("androidDiamond", status.getIntValue("androidDiamond"));
        r.put("iosDiamond", status.getIntValue("iosDiamond"));
        r.put("gold", status.getIntValue("gold"));
        r.put("gachaTicket", status.getIntValue("gachaTicket"));
        r.put("tenGachaTicket", status.getIntValue("tenGachaTicket"));
        r.put("recruitLicense", status.getIntValue("recruitLicense"));
        r.put("instantFinishTicket", status.getIntValue("instantFinishTicket"));
        r.put("practiceTicket", status.getIntValue("practiceTicket"));
        r.put("socialPoint", status.getIntValue("socialPoint"));
        r.put("ap", status.getIntValue("ap"));
        r.put("maxAp", status.getIntValue("maxAp"));
        return r;
    }

    private static JSONArray ownedChars(JSONObject user) {
        JSONArray list = new JSONArray();
        if (user == null) {
            return list;
        }
        JSONObject troop = user.getJSONObject("troop");
        JSONObject chars = troop == null ? null : troop.getJSONObject("chars");
        if (chars == null) {
            return list;
        }
        for (String instId : chars.keySet()) {
            JSONObject c = chars.getJSONObject(instId);
            if (c == null) {
                continue;
            }
            String charId = c.getString("charId");
            JSONObject meta = ArknightsApplication.characterJson == null ? null
                    : ArknightsApplication.characterJson.getJSONObject(charId);
            JSONObject o = new JSONObject(true);
            o.put("instId", instId);
            o.put("charId", charId);
            o.put("name", meta == null ? charId : meta.getString("name"));
            o.put("rarity", meta == null ? 0 : tierToInt(meta.getString("rarity")));
            o.put("profession", meta == null ? "" : meta.getString("profession"));
            o.put("level", c.getIntValue("level"));
            o.put("exp", c.getIntValue("exp"));
            o.put("evolvePhase", c.getIntValue("evolvePhase"));
            o.put("favorPoint", c.getIntValue("favorPoint"));
            o.put("potentialRank", c.getIntValue("potentialRank"));
            o.put("mainSkillLvl", c.getIntValue("mainSkillLvl"));
            o.put("defaultSkillIndex", c.getIntValue("defaultSkillIndex"));
            o.put("skin", c.getString("skin"));
            JSONArray skills = c.getJSONArray("skills");
            int unlocked = 0;
            int specialize = 0;
            if (skills != null) {
                for (int i = 0; i < skills.size(); i++) {
                    JSONObject s = skills.getJSONObject(i);
                    if (s == null) {
                        continue;
                    }
                    if (s.getIntValue("unlock") == 1) {
                        unlocked++;
                    }
                    int sp = s.getIntValue("specializeLevel");
                    if (sp > specialize) {
                        specialize = sp;
                    }
                }
            }
            o.put("skillCount", unlocked);
            o.put("specializeLevel", specialize);
            list.add(o);
        }
        list.sort((a, b) -> {
            JSONObject x = (JSONObject) a;
            JSONObject y = (JSONObject) b;
            int c = Integer.compare(y.getIntValue("rarity"), x.getIntValue("rarity"));
            if (c != 0) {
                return c;
            }
            c = Integer.compare(y.getIntValue("level"), x.getIntValue("level"));
            if (c != 0) {
                return c;
            }
            return String.valueOf(x.getString("charId")).compareTo(String.valueOf(y.getString("charId")));
        });
        return list;
    }

    // ------------------------------------------------------------------ 目录：道具 / 干员

    @GetMapping("/api/catalog/items")
    public JSONObject catalogItems(@RequestHeader(value = "GMKey", required = false) String key,
                                   @RequestParam(value = "q", required = false, defaultValue = "") String q) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        String needle = q.trim().toLowerCase(Locale.ROOT);
        List<JSONObject> matches = new ArrayList<>();
        JSONObject table = ArknightsApplication.itemTable;
        if (table != null) {
            for (String id : table.keySet()) {
                JSONObject item = table.getJSONObject(id);
                if (item == null) {
                    continue;
                }
                String name = item.getString("name");
                if (name == null || name.isEmpty()) {
                    continue;
                }
                if (!needle.isEmpty()
                        && !name.toLowerCase(Locale.ROOT).contains(needle)
                        && !id.toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                JSONObject o = new JSONObject(true);
                o.put("id", id);
                o.put("name", name);
                o.put("rarity", tierToInt(item.getString("rarity")));
                o.put("itemType", item.getString("itemType"));
                o.put("classifyType", item.getString("classifyType"));
                matches.add(o);
            }
        }
        matches.sort((a, b) -> {
            int c = Integer.compare(b.getIntValue("rarity"), a.getIntValue("rarity"));
            if (c != 0) {
                return c;
            }
            return a.getString("name").compareTo(b.getString("name"));
        });
        int limit = 80;
        JSONArray list = new JSONArray();
        for (int i = 0; i < matches.size() && i < limit; i++) {
            list.add(matches.get(i));
        }
        JSONObject out = ok();
        out.put("items", list);
        out.put("total", matches.size());
        out.put("truncated", matches.size() > limit);
        return out;
    }

    @GetMapping("/api/catalog/chars")
    public JSONObject catalogChars(@RequestHeader(value = "GMKey", required = false) String key,
                                   @RequestParam(value = "q", required = false, defaultValue = "") String q) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        String needle = q.trim().toLowerCase(Locale.ROOT);
        List<JSONObject> matches = new ArrayList<>();
        JSONObject table = ArknightsApplication.characterJson;
        if (table != null) {
            for (String id : table.keySet()) {
                JSONObject c = table.getJSONObject(id);
                if (c == null) {
                    continue;
                }
                String prof = c.getString("profession");
                if ("TRAP".equals(prof) || "TOKEN".equals(prof)) {
                    continue;
                }
                String name = c.getString("name");
                if (name == null || name.isEmpty()) {
                    continue;
                }
                if (!needle.isEmpty()
                        && !name.toLowerCase(Locale.ROOT).contains(needle)
                        && !id.toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                JSONObject o = new JSONObject(true);
                o.put("id", id);
                o.put("name", name);
                o.put("rarity", tierToInt(c.getString("rarity")));
                o.put("profession", prof == null ? "" : prof);
                o.put("subProfessionId", c.getString("subProfessionId"));
                matches.add(o);
            }
        }
        matches.sort((a, b) -> {
            int c = Integer.compare(b.getIntValue("rarity"), a.getIntValue("rarity"));
            if (c != 0) {
                return c;
            }
            return a.getString("name").compareTo(b.getString("name"));
        });
        int limit = 100;
        JSONArray list = new JSONArray();
        for (int i = 0; i < matches.size() && i < limit; i++) {
            list.add(matches.get(i));
        }
        JSONObject out = ok();
        out.put("chars", list);
        out.put("total", matches.size());
        out.put("truncated", matches.size() > limit);
        return out;
    }

    // ------------------------------------------------------------------ 发放

    @PostMapping("/api/send/item")
    public JSONObject sendItem(@RequestHeader(value = "GMKey", required = false) String key,
                               @RequestBody(required = false) JSONObject body) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        if (body == null) {
            return fail(400, "缺少请求体");
        }
        long uid = body.getLongValue("uid");
        String itemId = body.getString("itemId");
        int count = body.getIntValue("count");
        if (uid <= 0) {
            return fail(400, "缺少 uid");
        }
        if (itemId == null || itemId.trim().isEmpty()) {
            return fail(400, "缺少 itemId");
        }
        if (count <= 0 || count > 10000000) {
            return fail(400, "数量需在 1–10000000 之间");
        }
        JSONObject item = ArknightsApplication.itemTable == null ? null
                : ArknightsApplication.itemTable.getJSONObject(itemId);
        if (item == null) {
            return fail(404, "道具 " + itemId + " 不存在于 item_table");
        }
        String itemType = item.getString("itemType");
        if (itemType == null || itemType.isEmpty()) {
            return fail(400, "道具 " + itemId + " 没有 itemType，无法发放");
        }
        String itemName = item.getString("name");

        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> accounts = userDao.queryAccountByUid(uid);
            if (accounts.size() != 1) {
                return fail(404, "找不到账号 " + uid);
            }
            JSONObject user = parseUser(accounts.get(0));
            if (user == null || user.getJSONObject("status") == null) {
                return fail(409, "该账号尚未完成首次登录初始化，无法发放道具");
            }
            JSONObject req = new JSONObject(true);
            req.put("id", itemId);
            req.put("type", itemType);
            req.put("count", count);
            try {
                processArray.handleUserDataChange(req, user, uid, 0);
            } catch (Exception e) {
                LOGGER.error("Web GM 发放道具失败 uid={} item={} type={} x{}", uid, itemId, itemType, count, e);
                return fail(500, "发放失败: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            userDao.setUserData(uid, user);
            JSONObject out = ok();
            out.put("msg", "已发放 " + itemName + " ×" + count);
            out.put("uid", uid);
            out.put("itemId", itemId);
            out.put("itemName", itemName);
            out.put("itemType", itemType);
            out.put("count", count);
            out.put("resources", resourcesFrom(user.getJSONObject("status")));
            return out;
        }
    }

    @PostMapping("/api/send/character")
    public JSONObject sendCharacter(@RequestHeader(value = "GMKey", required = false) String key,
                                    @RequestBody(required = false) JSONObject body) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        if (body == null) {
            return fail(400, "缺少请求体");
        }
        long uid = body.getLongValue("uid");
        String charId = body.getString("charId");
        int count = body.containsKey("count") ? body.getIntValue("count") : 1;
        if (uid <= 0) {
            return fail(400, "缺少 uid");
        }
        if (charId == null || charId.trim().isEmpty()) {
            return fail(400, "缺少 charId");
        }
        if (count < 1 || count > 6) {
            return fail(400, "发放次数需在 1–6 之间");
        }
        JSONObject meta = ArknightsApplication.characterJson == null ? null
                : ArknightsApplication.characterJson.getJSONObject(charId);
        if (meta == null) {
            return fail(404, "干员 " + charId + " 不存在于 character_table");
        }
        String prof = meta.getString("profession");
        if ("TRAP".equals(prof) || "TOKEN".equals(prof)) {
            return fail(400, "该条目是召唤物/陷阱，不是可发放的干员");
        }
        String charName = meta.getString("name");

        synchronized (ArknightsApplication.userLock(uid)) {
            List<Account> accounts = userDao.queryAccountByUid(uid);
            if (accounts.size() != 1) {
                return fail(404, "找不到账号 " + uid);
            }
            JSONObject user = parseUser(accounts.get(0));
            if (user == null || user.getJSONObject("status") == null) {
                return fail(409, "该账号尚未完成首次登录初始化，无法发放干员");
            }
            JSONArray got;
            try {
                got = processArray.grantChar(user, charId, count);
            } catch (Exception e) {
                LOGGER.error("Web GM 发放干员失败 uid={} char={} x{}", uid, charId, count, e);
                return fail(500, "发放失败: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            userDao.setUserData(uid, user);
            JSONObject out = ok();
            out.put("msg", "已发放干员 " + charName + " ×" + count);
            out.put("uid", uid);
            out.put("charId", charId);
            out.put("charName", charName);
            out.put("got", got);
            return out;
        }
    }

    // ------------------------------------------------------------------ 卡池

    private static JSONObject gachaTable() {
        long ts = ArknightsApplication.lastReloadTs;
        JSONObject cache = gachaTableCache;
        if (cache != null && gachaTableCacheTs == ts) {
            return cache;
        }
        JSONObject t = IOTools.ReadJsonFile(dataDir() + "/excel/gacha_table.json");
        if (t == null) {
            t = new JSONObject(true);
        }
        gachaTableCache = t;
        gachaTableCacheTs = ts;
        return t;
    }

    private static JSONObject poolRow(String poolId) {
        JSONObject table = gachaTable();
        JSONArray rows = table.getJSONArray("gachaPoolClient");
        if (rows == null) {
            return null;
        }
        for (int i = 0; i < rows.size(); i++) {
            JSONObject r = rows.getJSONObject(i);
            if (r != null && poolId.equals(r.getString("gachaPoolId"))) {
                return r;
            }
        }
        return null;
    }

    private static JSONObject poolRowJson(JSONObject row, long now) {
        long open = row.getLongValue("openTime");
        long end = row.getLongValue("endTime");
        JSONObject o = new JSONObject(true);
        o.put("id", row.getString("gachaPoolId"));
        o.put("name", row.getString("gachaPoolName"));
        o.put("ruleType", row.getString("gachaRuleType"));
        o.put("openTime", open);
        o.put("endTime", end);
        o.put("summary", row.getString("gachaPoolSummary"));
        o.put("open", open <= now && now <= end);
        return o;
    }

    private static JSONArray gachaPoolRows(long now, String q) {
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<JSONObject> list = new ArrayList<>();
        JSONObject table = gachaTable();
        JSONArray rows = table.getJSONArray("gachaPoolClient");
        if (rows != null) {
            for (int i = 0; i < rows.size(); i++) {
                JSONObject r = rows.getJSONObject(i);
                if (r == null) {
                    continue;
                }
                String id = r.getString("gachaPoolId");
                String name = r.getString("gachaPoolName");
                String rule = r.getString("gachaRuleType");
                if (!needle.isEmpty()
                        && !String.valueOf(id).toLowerCase(Locale.ROOT).contains(needle)
                        && !String.valueOf(name).toLowerCase(Locale.ROOT).contains(needle)
                        && !String.valueOf(rule).toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                list.add(poolRowJson(r, now));
            }
        }
        list.sort((a, b) -> {
            boolean oa = a.getBooleanValue("open");
            boolean ob = b.getBooleanValue("open");
            if (oa != ob) {
                return oa ? -1 : 1;
            }
            int c = Long.compare(b.getLongValue("openTime"), a.getLongValue("openTime"));
            if (c != 0) {
                return c;
            }
            return String.valueOf(a.getString("id")).compareTo(String.valueOf(b.getString("id")));
        });
        JSONArray arr = new JSONArray();
        arr.addAll(list);
        return arr;
    }

    @GetMapping("/api/gacha/pools")
    public JSONObject gachaPools(@RequestHeader(value = "GMKey", required = false) String key,
                                 @RequestParam(value = "q", required = false, defaultValue = "") String q) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        long now = ArknightsApplication.getTimestamp();
        JSONArray pools = gachaPoolRows(now, q);
        JSONObject out = ok();
        out.put("pools", pools);
        out.put("total", pools.size());
        out.put("now", now);
        return out;
    }

    private static JSONObject charBrief(String charId) {
        JSONObject o = new JSONObject(true);
        o.put("id", charId);
        JSONObject meta = ArknightsApplication.characterJson == null ? null
                : ArknightsApplication.characterJson.getJSONObject(charId);
        o.put("name", meta == null ? charId : meta.getString("name"));
        o.put("rarity", meta == null ? 0 : tierToInt(meta.getString("rarity")));
        return o;
    }

    private static JSONArray charBriefs(JSONArray ids) {
        JSONArray arr = new JSONArray();
        if (ids == null) {
            return arr;
        }
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.getString(i);
            if (id != null) {
                arr.add(charBrief(id));
            }
        }
        return arr;
    }

    @GetMapping("/api/gacha/pool")
    public JSONObject gachaPool(@RequestHeader(value = "GMKey", required = false) String key,
                                @RequestParam("poolId") String poolId) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        if (poolId == null || !SAFE_ID.matcher(poolId).matches()) {
            return fail(400, "poolId 非法");
        }
        JSONObject row = poolRow(poolId);
        if (row == null) {
            return fail(404, "gacha_table 中找不到卡池 " + poolId);
        }
        long now = ArknightsApplication.getTimestamp();
        JSONObject out = ok();
        out.put("pool", poolRowJson(row, now));

        JSONObject dyn = row.getJSONObject("dynMeta");
        if (dyn != null) {
            JSONObject dynOut = new JSONObject(true);
            dynOut.put("detailTitle", stripTags(dyn.getString("detailTitle")));
            dynOut.put("detailInfo", stripTags(dyn.getString("detailInfo")));
            dynOut.put("homeIntroDesc", stripTags(dyn.getString("homeIntroDesc")));
            out.put("dynText", dynOut);
        }
        out.put("detailText", stripTags(row.getString("gachaPoolDetail")));

        JSONObject file = IOTools.ReadJsonFile(dataDir() + "/gacha/" + poolId + ".json");
        boolean hasFile = file != null;
        out.put("hasFile", hasFile);
        JSONArray upGroups = new JSONArray();
        JSONArray availSummary = new JSONArray();
        if (hasFile) {
            JSONObject di = file.getJSONObject("detailInfo");
            if (di != null) {
                JSONObject up = di.getJSONObject("upCharInfo");
                JSONArray perCharList = up == null ? null : up.getJSONArray("perCharList");
                if (perCharList != null) {
                    for (int i = 0; i < perCharList.size(); i++) {
                        JSONObject g = perCharList.getJSONObject(i);
                        if (g == null) {
                            continue;
                        }
                        JSONObject o = new JSONObject(true);
                        o.put("rarity", g.getIntValue("rarityRank") + 1);
                        o.put("percent", g.get("percent"));
                        o.put("count", g.getIntValue("count"));
                        o.put("chars", charBriefs(g.getJSONArray("charIdList")));
                        upGroups.add(o);
                    }
                }
                JSONObject av = di.getJSONObject("availCharInfo");
                JSONArray perAvail = av == null ? null : av.getJSONArray("perAvailList");
                if (perAvail != null) {
                    for (int i = 0; i < perAvail.size(); i++) {
                        JSONObject g = perAvail.getJSONObject(i);
                        if (g == null) {
                            continue;
                        }
                        JSONArray ids = g.getJSONArray("charIdList");
                        JSONObject o = new JSONObject(true);
                        o.put("rarity", g.getIntValue("rarityRank") + 1);
                        o.put("count", ids == null ? 0 : ids.size());
                        availSummary.add(o);
                    }
                }
            }
        }
        // 部分池子（中坚甄选 / 归航寻访）up 干员放在 dynMeta 里，不在 perCharList
        JSONArray extraGroups = new JSONArray();
        if (dyn != null) {
            JSONArray attain = dyn.getJSONArray("attainRare6CharList");
            if (attain != null && attain.size() > 0) {
                JSONObject o = new JSONObject(true);
                o.put("label", "本期可选 6★ 干员");
                o.put("chars", charBriefs(attain));
                extraGroups.add(o);
            }
            JSONObject pick = dyn.getJSONObject("rarityPickCharDict");
            if (pick != null) {
                for (String tier : pick.keySet()) {
                    JSONObject o = new JSONObject(true);
                    o.put("label", "自选范围 " + tierToInt(tier) + "★");
                    o.put("chars", charBriefs(pick.getJSONArray(tier)));
                    extraGroups.add(o);
                }
            }
        }
        out.put("upGroups", upGroups);
        out.put("extraUpGroups", extraGroups);
        out.put("availSummary", availSummary);
        return out;
    }

    // ------------------------------------------------------------------ 活动

    private static JSONArray activityRows(long now, String q) {
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<JSONObject> list = new ArrayList<>();
        JSONObject table = activity.activityTable();
        JSONObject basic = table == null ? null : table.getJSONObject("basicInfo");
        if (basic != null) {
            for (String id : basic.keySet()) {
                JSONObject a = basic.getJSONObject(id);
                if (a == null) {
                    continue;
                }
                String name = a.getString("name");
                String type = a.getString("type");
                if (!needle.isEmpty()
                        && !id.toLowerCase(Locale.ROOT).contains(needle)
                        && !String.valueOf(name).toLowerCase(Locale.ROOT).contains(needle)
                        && !String.valueOf(type).toLowerCase(Locale.ROOT).contains(needle)) {
                    continue;
                }
                long start = a.getLongValue("startTime");
                long end = a.getLongValue("endTime");
                JSONObject o = new JSONObject(true);
                o.put("id", id);
                o.put("name", name == null ? id : name);
                o.put("type", type == null ? "" : type);
                o.put("startTime", start);
                o.put("endTime", end);
                o.put("open", start > 0 && end > 0 && start <= now && now <= end);
                list.add(o);
            }
        }
        list.sort((a, b) -> {
            boolean oa = a.getBooleanValue("open");
            boolean ob = b.getBooleanValue("open");
            if (oa != ob) {
                return oa ? -1 : 1;
            }
            int c = Long.compare(b.getLongValue("startTime"), a.getLongValue("startTime"));
            if (c != 0) {
                return c;
            }
            return String.valueOf(a.getString("id")).compareTo(String.valueOf(b.getString("id")));
        });
        JSONArray arr = new JSONArray();
        arr.addAll(list);
        return arr;
    }

    @GetMapping("/api/activities")
    public JSONObject activities(@RequestHeader(value = "GMKey", required = false) String key,
                                 @RequestParam(value = "q", required = false, defaultValue = "") String q) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        long now = ArknightsApplication.getTimestamp();
        JSONArray acts = activityRows(now, q);
        JSONObject out = ok();
        out.put("activities", acts);
        out.put("total", acts.size());
        out.put("now", now);
        return out;
    }

    // ------------------------------------------------------------------ 热重载

    @PostMapping("/api/reload")
    public JSONObject reload(@RequestHeader(value = "GMKey", required = false) String key) {
        if (!authed(key)) {
            return fail(401, "GMKey 不正确");
        }
        long start = System.currentTimeMillis();
        try {
            ArknightsApplication.reloadServerConfig();
        } catch (Exception e) {
            LOGGER.error("Web GM 热重载失败", e);
            return fail(500, "热重载失败: " + e.getMessage());
        }
        JSONObject out = ok();
        out.put("msg", "已重新载入配置与数据（活动/时间/抽卡配置立即生效；卡池表变动需重启服务端）");
        out.put("costMs", System.currentTimeMillis() - start);
        out.put("time", timeInfo());
        return out;
    }
}
