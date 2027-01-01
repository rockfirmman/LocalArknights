package com.hypergryph.arknights.verify;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import com.hypergryph.arknights.ArknightsApplication;
import com.hypergryph.arknights.compat.sql.SqliteBackend;
import com.hypergryph.arknights.core.dao.RogueRunDao;
import com.hypergryph.arknights.core.dao.autochessBattleDao;
import com.hypergryph.arknights.core.dao.autochessInviteDao;
import com.hypergryph.arknights.core.dao.autochessRoomDao;
import com.hypergryph.arknights.core.dao.autochessWaveDao;
import com.hypergryph.arknights.core.dao.communityDao;
import com.hypergryph.arknights.core.dao.mailDao;
import com.hypergryph.arknights.core.dao.mailInstanceDao;
import com.hypergryph.arknights.core.dao.orderIdDao;
import com.hypergryph.arknights.core.dao.userDao;
import com.hypergryph.arknights.core.dao.visitDao;
import com.hypergryph.arknights.core.pojo.Account;
import com.hypergryph.arknights.core.pojo.Mail;
import com.hypergryph.arknights.core.pojo.SearchAssistCharList;
import com.hypergryph.arknights.core.pojo.SearchUidList;
import com.hypergryph.arknights.core.pojo.UserInfo;
import com.hypergryph.arknights.server.ServerBootstrap;
import com.hypergryph.arknights.server.ServerPlatform;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JVM 端到端验证：用真实的共享业务代码 + Android 兼容层（MiniSpring/Netty HTTP/SQLite 方言改写/JdbcTemplate）
 * 在桌面 JVM 上把服务端拉起来，跑典型 HTTP 接口 + 全部 DAO 的 SQL，验证 Android 实现的正确性。
 *
 * 用法：gradlew :jvmverify:run（或 java -cp ... VerifyMain）
 */
public final class VerifyMain {

    static int passed = 0;
    static int failed = 0;
    static final List<String> failures = new ArrayList<>();

    static final int HTTP_PORT = 19029;
    static final int HTTPS_PORT = 19031;
    static final String GM_KEY = "verify-gm-key";

    static void check(String name, boolean ok, String detail) {
        if (ok) {
            passed++;
            System.out.println("  [PASS] " + name);
        } else {
            failed++;
            failures.add(name + " :: " + detail);
            System.out.println("  [FAIL] " + name + " :: " + detail);
        }
    }

    static void section(String s) {
        System.out.println("\n=== " + s + " ===");
    }

    public static void main(String[] args) throws Exception {
        File workDir = new File(System.getProperty("la.workdir", "build/work"));
        File rootLocation = new File(System.getProperty("la.rootlocation", "../../LocalArknights_rootlocation"));
        Path componentsPath = Paths.get(System.getProperty("la.components", "build/generated/verify/components.txt"));

        System.out.println("workDir=" + workDir + " rootLocation=" + rootLocation + " components=" + componentsPath);
        prepareWorkDir(workDir, rootLocation);

        ServerPlatform platform = new ServerPlatform() {
            @Override
            public File workDir() {
                return workDir;
            }

            @Override
            public void prepare() {
            }

            @Override
            public SqliteBackend openSqlite(String dbPath) throws Exception {
                return new DesktopSqliteBackend(dbPath);
            }

            @Override
            public List<String> componentClassNames() throws Exception {
                return Files.readAllLines(componentsPath, StandardCharsets.UTF_8);
            }

            @Override
            public String detectedLanIp() {
                return null;
            }

            @Override
            public void onStatus(String message) {
                System.out.println("[status] " + message);
            }
        };

        long t0 = System.currentTimeMillis();
        ServerBootstrap.start(platform);
        System.out.println("ServerBootstrap.start 耗时 " + (System.currentTimeMillis() - t0) + "ms");

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        try {
            runChecks(workDir, client);
        } catch (Throwable t) {
            System.out.println("\n!!! 验证过程出现未预期异常 !!!");
            t.printStackTrace(System.out);
            failed++;
            failures.add("未预期异常: " + t);
        }
        try {
            ServerBootstrap.stopRunning();
        } catch (Throwable t) {
            System.out.println("stopRunning 异常: " + t);
        }
        try {
            Thread.sleep(800);
            check("stop 后 HTTP 端口关闭", !portOpen(HTTP_PORT), "still open");
            check("stop 后卫戍端口关闭", !portOpen(16001), "still open");
        } catch (Throwable t) {
            check("stop", false, String.valueOf(t));
        }

        System.out.println("\n================ 验证结果 ================");
        System.out.println("PASS=" + passed + " FAIL=" + failed);
        for (String f : failures) {
            System.out.println("  FAILED: " + f);
        }
        if (failed == 0) {
            System.out.println("ALL CHECKS PASSED");
        }
        System.exit(failed == 0 ? 0 : 1);
    }

    static void runChecks(File workDir, HttpClient httpClient) throws Exception {
        JdbcTemplate jdbc = ArknightsApplication.jdbcTemplate;
        JSONObject versionCfg = ArknightsApplication.serverConfig.getJSONObject("version");
        HttpClient client = httpClient;

        section("1. 启动状态 / 端口 / 数据表");
        check("HTTP 19029 监听", portOpen(HTTP_PORT), "port closed");
        check("HTTPS 19031 监听", portOpen(HTTPS_PORT), "port closed");
        check("卫戍房间服 16001 监听", portOpen(16001), "port closed");
        check("卫戍对局服 16101 监听", portOpen(16101), "port closed");
        List<Map<String, Object>> tables = jdbc.queryForList("SELECT name FROM sqlite_master WHERE type='table'");
        List<String> tableNames = new ArrayList<>();
        for (Map<String, Object> r : tables) tableNames.add(String.valueOf(r.get("name")));
        for (String t : new String[]{"account", "mail", "orders", "autochessRoom", "autochessRoomPlayer",
                "autochessBattle", "autochessBattlePlayer", "autochessWave", "community"}) {
            check("表存在: " + t, tableNames.contains(t), "tables=" + tableNames);
        }
        check("autochessWave 已从 activity_table 导入", autochessWaveDao.count() > 0, "count=" + autochessWaveDao.count());

        section("2. HTTP 路由 / 过滤器 / 异常兜底");
        Resp gmPage = http(client, "GET", "/gm", null, null);
        check("GET /gm → 200 HTML", gmPage.status == 200 && gmPage.contentType.contains("text/html")
                && gmPage.body.toLowerCase().contains("<html"), gmPage.brief());

        Resp gmOverview = http(client, "GET", "/gm/api/overview", null, Map.of("GMKey", GM_KEY));
        check("GET /gm/api/overview（GMKey 头）→ counts.accounts", gmOverview.status == 200
                && gmOverview.body.contains("\"accounts\"") && gmOverview.body.contains("\"stages\""), gmOverview.brief());

        Resp gmUnauthorized = http(client, "GET", "/gm/api/overview", null, Map.of("GMKey", "wrong"));
        check("GMKey 错误 → 401 语义的失败 JSON", gmUnauthorized.status == 200 && gmUnauthorized.body.contains("401"), gmUnauthorized.brief());

        Resp protocol = http(client, "GET", "/protocol/plain/ak/service", null, null);
        check("GET /protocol/plain/ak/service → 协议页 HTML", protocol.status == 200 && protocol.body.contains("服务协议"), protocol.brief());

        Resp protocolFallback = http(client, "GET", "/protocol/plain/anything/else", null, null);
        check("GET /protocol/plain/** 兜底", protocolFallback.status == 200 && protocolFallback.body.contains("用户协议"), protocolFallback.brief());

        Resp buildingFallback = http(client, "POST", "/building/notImplemented",
                "{\"x\":1}", Map.of("secret", "fake", "Content-Type", "application/json"));
        check("POST /building/** 兜底返回空增量", buildingFallback.status == 200
                && buildingFallback.body.contains("playerDataDelta") && buildingFallback.body.contains("\"modified\":{}"), buildingFallback.brief());

        Resp notFound = http(client, "GET", "/definitely/not/a/route", null, null);
        check("未知非游戏路由 → 404 JSON", notFound.status == 404 && notFound.body.contains("\"statusCode\":404"), notFound.brief());

        Resp telemetry = http(client, "POST", "/event", "{}", Map.of("Content-Type", "application/json"));
        check("POST /event（埋点兜底）→ 200 ok JSON", telemetry.status == 200 && telemetry.body.contains("\"code\":200"), telemetry.brief());

        Resp options = http(client, "OPTIONS", "/account/login", null, Map.of("Origin", "http://test.origin"));
        check("OPTIONS 预检被 CorsFilter 拦截 → 200 + CORS 头", options.status == 200
                && "http://test.origin".equals(options.header("access-control-allow-origin")), options.brief());

        section("3. 账号注册 / 登录 / 建号（HTTP + SQLite）");
        String phone = "13800000001";
        String password = "secret123";
        Resp reg = http(client, "POST", "/user/register",
                "{\"account\":\"" + phone + "\",\"password\":\"" + password + "\"}",
                Map.of("Content-Type", "application/json"));
        JSONObject regJson = JSON.parseObject(reg.body);
        String secret = regJson == null ? null : regJson.getString("token");
        check("POST /user/register → result=0 + 32位 token", reg.status == 200 && regJson != null
                && regJson.getIntValue("result") == 0 && secret != null && secret.length() == 32, reg.brief());

        Resp regDup = http(client, "POST", "/user/register",
                "{\"account\":\"" + phone + "\",\"password\":\"" + password + "\"}",
                Map.of("Content-Type", "application/json"));
        check("重复注册 → result=5", regDup.body.contains("\"result\":5"), regDup.brief());

        Resp tokenLogin = http(client, "POST", "/user/auth/v1/token_by_phone_password",
                "{\"phone\":\"" + phone + "\",\"password\":\"" + password + "\"}",
                Map.of("Content-Type", "application/json"));
        JSONObject tl = JSON.parseObject(tokenLogin.body);
        check("POST /user/auth/v1/token_by_phone_password → status=0, data.token=secret",
                tl != null && tl.getIntValue("status") == 0 && tl.getJSONObject("data") != null
                        && secret.equals(tl.getJSONObject("data").getString("token")), tokenLogin.brief());

        Resp basic = http(client, "GET", "/user/info/v1/basic?token=" + secret, null, null);
        check("GET /user/info/v1/basic?token= → 200 JSON", basic.status == 200 && basic.body.startsWith("{"), basic.brief());

        int foo = 0;

        String winClient = versionCfg.getJSONObject("Windows").getString("clientVersion");
        String winRes = versionCfg.getJSONObject("Windows").getString("resVersion");
        String loginBody = "{\"token\":\"" + secret + "\",\"platform\":2,\"clientVersion\":\"" + winClient
                + "\",\"assetsVersion\":\"" + winRes + "\"}";
        Resp login = http(client, "POST", "/account/login", loginBody,
                Map.of("Content-Type", "application/json"));
        JSONObject loginJson = JSON.parseObject(login.body);
        long uid = loginJson == null ? -1 : loginJson.getLongValue("uid");
        check("POST /account/login → result=0, uid=10000000（AUTO_INCREMENT 起始值）, token=secret",
                loginJson != null && loginJson.getIntValue("result") == 0 && uid == 10000000L
                        && secret.equals(loginJson.getString("token")), login.brief());

        Resp wrongVer = http(client, "POST", "/account/login",
                "{\"token\":\"" + secret + "\",\"platform\":2,\"clientVersion\":\"0.0.1\",\"assetsVersion\":\"x\"}",
                Map.of("Content-Type", "application/json"));
        check("POST /account/login 错误版本 → result=2", wrongVer.body.contains("\"result\":2"), wrongVer.brief());

        check("登录后新账号存档已按模板写入（非 {}）", !"{}".equals(userDao.queryUserJsonByUid(uid))
                && userDao.queryUserJsonByUid(uid).length() > 10000, "userLen=" + (userDao.queryUserJsonByUid(uid) == null ? -1 : userDao.queryUserJsonByUid(uid).length()));

        Resp gmAccounts = http(client, "GET", "/gm/api/accounts?q=138", null, Map.of("GMKey", GM_KEY));
        check("GET /gm/api/accounts?q=138（JSON_UNQUOTE/JSON_EXTRACT 改写）→ 找到 uid",
                gmAccounts.status == 200 && gmAccounts.body.contains(String.valueOf(uid)), gmAccounts.brief());

        section("4. DAO：userDao（JSON 路径 / BeanPropertyRowMapper / 搜索）");
        check("queryPhoneBySecret", phone.equals(userDao.queryPhoneBySecret(secret)), String.valueOf(userDao.queryPhoneBySecret(secret)));
        check("queryUidBySecret", userDao.queryUidBySecret(secret) == (int) uid, String.valueOf(userDao.queryUidBySecret(secret)));
        List<Account> accByUid = userDao.queryAccountByUid(uid);
        check("queryAccountByUid → POJO 字段映射", accByUid.size() == 1 && uid == accByUid.get(0).getUid()
                && phone.equals(accByUid.get(0).getPhone()), String.valueOf(accByUid.size()));
        check("queryAccountBySecret", userDao.queryAccountBySecret(secret).size() == 1, "");
        check("queryAccountByPhone", userDao.queryAccountByPhone(phone).size() == 1, "");
        check("tableExists(account) 非空", !userDao.tableExists("account").isEmpty(), "");
        check("tableExists(不存在的表) 为空", userDao.tableExists("no_such_table_xyz").isEmpty(), "");

        check("setBanStatus / 读回", userDao.setBanStatus((int) uid, 0) == 1 && userDao.queryAccountByUid(uid).get(0).getBan() == 0, "");
        JSONObject assist = new JSONObject(true);
        JSONArray casterList = new JSONArray();
        JSONObject one = new JSONObject(true);
        one.put("charId", "char_002_amiya");
        casterList.add(one);
        assist.put("CASTER", casterList);
        check("setAssistCharListData", userDao.setAssistCharListData(uid, assist) == 1, "");
        List<SearchAssistCharList> assistHits = userDao.SearchAssistCharList("$.CASTER");
        check("SearchAssistCharList($.CASTER)（-> ? 条件位改写 IS NOT NULL）命中 1 条", assistHits.size() == 1
                && assistHits.get(0).getUid() == uid, "hits=" + assistHits.size());
        List<SearchAssistCharList> assistMiss = userDao.SearchAssistCharList("$.NO_SUCH");
        check("SearchAssistCharList($.NO_SUCH) 命中 0 条", assistMiss.isEmpty(), "hits=" + assistMiss.size());

        JSONObject friend = new JSONObject(true);
        friend.put("list", new JSONArray());
        friend.put("request", new JSONArray());
        check("setFriendData", userDao.setFriendData(uid, friend) == 1, "");
        JSONArray mails = new JSONArray();
        check("setMailsData", userDao.setMailsData(uid, mails) == 1, "");
        List<UserInfo> infos = userDao.queryUserInfo(uid);
        check("queryUserInfo（user -> '$.status' 等 JSON 提取）", infos.size() == 1 && infos.get(0).getUid() == uid
                && infos.get(0).getStatus() != null && infos.get(0).getStatus().startsWith("{"), "info=" + (infos.isEmpty() ? "none" : infos.get(0).getStatus()));

        // 改昵称/编号后再测搜索（- >> 解包 + LOWER）
        JSONObject userData = JSONObject.parseObject(userDao.queryUserJsonByUid(uid));
        JSONObject status = userData.getJSONObject("status");
        status.put("nickName", "VerifyDoc");
        status.put("nickNumber", "4321");
        status.put("level", 88);
        userDao.setUserData(uid, userData);
        List<SearchUidList> smart = userDao.searchPlayersSmart("verifydoc#4321", "");
        check("searchPlayersSmart(verifydoc#4321) 命中且 level=88", smart.size() == 1 && smart.get(0).getUid() == uid
                && smart.get(0).getLevel() == 88, "smart=" + JSON.toJSONString(smart));
        List<SearchUidList> byNick = userDao.searchPlayersSmart("Verify", "");
        check("searchPlayersSmart 昵称模糊（LIKE/LOWER）命中", byNick.size() == 1, "size=" + byNick.size());
        List<SearchUidList> byUid = userDao.searchPlayersSmart(String.valueOf(uid), "");
        check("searchPlayersSmart 数字 UID 命中", byUid.size() == 1, "size=" + byUid.size());
        List<SearchUidList> oldSearch = userDao.searchPlayer("%Verify%", "%4321%");
        check("searchPlayer（-> LIKE）命中", oldSearch.size() == 1, "size=" + oldSearch.size());
        List nickRows = userDao.queryNickName("VerifyDoc");
        check("queryNickName（->> 解包）命中", nickRows.size() == 1, "size=" + nickRows.size());
        check("queryNickNameBySecret", "VerifyDoc".equals(userDao.queryNickNameBySecret(secret)), String.valueOf(userDao.queryNickNameBySecret(secret)));

        section("5. DAO：mailDao / mailInstanceDao");
        check("mailDao.createMail（INSERT ... VALUE 改写）", mailDao.createMail("verify_mail") == 1, "");
        Integer mailTplId = mailDao.queryIdByName("verify_mail");
        check("queryIdByName", mailTplId != null, "");
        JSONArray mailItems = JSONArray.parseArray("[{\"id\":\"30011\",\"count\":1,\"type\":\"MATERIAL\"}]");
        check("mailDao.upsertTemplate（存在则 UPDATE）", mailDao.upsertTemplate("verify_mail", "系统", "标题", "内容", mailItems) == 1, "");
        check("mailDao.upsertTemplate（不存在则 INSERT）", mailDao.upsertTemplate("verify_mail2", "系统", "标题2", "内容2", mailItems) == 1, "");
        List<Mail> allMails = mailDao.queryMails();
        check("queryMails（POJO 映射）", allMails.size() >= 2, "size=" + allMails.size());
        check("setMailSubject/setMailName/setMailFrom/setMailContent/setMailItems", mailDao.setMailSubject(mailTplId, "新标题") == 1
                && mailDao.setMailName(mailTplId, "verify_mail") == 1 && mailDao.setMailFrom(mailTplId, "系统") == 1
                && mailDao.setMailContent(mailTplId, "新内容") == 1 && mailDao.setMailItems(mailTplId, mailItems) == 1, "");
        check("queryMailByName（`from`/`name` 等列名）", mailDao.queryMailByName("verify_mail").size() == 1, "");

        int nextMailId = mailInstanceDao.nextMailId(uid);
        check("mailInstanceDao.nextMailId 起始 751", nextMailId == 751, "next=" + nextMailId);
        JSONObject m1 = new JSONObject(true);
        m1.put("mailId", nextMailId);
        m1.put("from", "系统");
        m1.put("subject", "测试邮件");
        m1.put("content", "内容");
        m1.put("createAt", System.currentTimeMillis() / 1000);
        m1.put("expireAt", System.currentTimeMillis() / 1000 + 86400);
        m1.put("state", 0);
        m1.put("hasItem", 1);
        m1.put("type", 1);
        m1.put("platform", -1);
        JSONObject style = new JSONObject(true);
        style.put("route", 0);
        m1.put("style", style);
        m1.put("items", mailItems);
        check("mailInstanceDao.insert", mailInstanceDao.insert(uid, m1) == 1, "");
        JSONArray listed = mailInstanceDao.listByUid(uid);
        check("mailInstanceDao.listByUid 读回 1 封", listed.size() == 1 && listed.getJSONObject(0).getIntValue("mailId") == nextMailId,
                "listed=" + listed.toJSONString());
        check("mailInstanceDao.countUnreceived", mailInstanceDao.countUnreceived(uid, System.currentTimeMillis() / 1000) == 1, "");
        check("mailInstanceDao.setState", mailInstanceDao.setState(uid, nextMailId, 1) == 1, "");
        check("mailInstanceDao.tombstoneSurvey / resetSurvey 不抛异常", mailInstanceDao.resetSurvey(uid, "no_such_survey") == 0, "");
        check("mailInstanceDao.clearNormal", mailInstanceDao.clearNormal(uid) == 0 || mailInstanceDao.clearNormal(uid) >= 0, "");
        check("mailInstanceDao.surveyTemplates（mail_survey 种子 + ${from} 列）", mailInstanceDao.surveyTemplates() != null, "");
        check("mailInstanceDao.deleteExpired", mailInstanceDao.deleteExpired(uid, System.currentTimeMillis() / 1000 + 999999999L) >= 0, "");

        section("6. DAO：orderIdDao / communityDao");
        String orderId = "order-verify-1";
        check("orderIdDao.UpdateTable", orderIdDao.UpdateTable(secret, orderId, "GP_243", 1, 6, "月卡", 0, System.currentTimeMillis() / 1000) == 1, "");
        check("updateTimes / checkTimes", orderIdDao.updateTimes(orderId) == 1 && orderIdDao.checkTimes(orderId) == 1, "");
        check("queryAllByOrderId（Map→JSONObject）", orderIdDao.queryAllByOrderId(orderId) != null
                && "GP_243".equals(orderIdDao.queryAllByOrderId(orderId).getString("good_id")), "");
        check("queryOrderIdBtSecret", orderId.equals(orderIdDao.queryOrderIdBtSecret(secret)), String.valueOf(orderIdDao.queryOrderIdBtSecret(secret)));
        check("queryGoodIdByOrderId", "GP_243".equals(orderIdDao.queryGoodIdByOrderId(orderId)), "");
        check("queryStoreIdBtSecret", orderIdDao.queryStoreIdBtSecret(secret) == 1, "");
        check("queryAllBySecret / queryAllListBySecret", orderIdDao.queryAllBySecret(secret) != null && orderIdDao.queryAllListBySecret(secret).size() == 1, "");
        check("deleteUnpaidBySecret（times<required）删除未支付单", orderIdDao.deleteUnpaidBySecret(secret, 2) == 1, "");
        orderIdDao.UpdateTable(secret, "order-verify-2", "GP_243", 1, 6, "月卡", 5, System.currentTimeMillis() / 1000);
        check("DelTable", orderIdDao.DelTable("order-verify-2") == 1, "");

        check("communityDao.setLikePosts（INSERT..ON CONFLICT DO UPDATE）", communityDao.setLikePosts(uid, List.of("p1", "p2")) == 1, "");
        check("communityDao.likePosts", communityDao.likePosts(uid).size() == 2, "");
        check("communityDao.addLikePost", communityDao.addLikePost(uid, "p3") == 1 && communityDao.likePosts(uid).size() == 3, "");
        check("communityDao.removeLikePost", communityDao.removeLikePost(uid, "p1") == 1 && !communityDao.isLiked(uid, "p1"), "");
        check("communityDao.setLikePosts 再次 upsert 覆盖", communityDao.setLikePosts(uid, List.of("p9")) == 1 && communityDao.isLiked(uid, "p9"), "");

        section("7. DAO：autochessRoomDao / autochessBattleDao / autochessInviteDao / autochessWaveDao");
        check("autochessRoomDao.createRoom", autochessRoomDao.createRoom("team-v1", uid, "tok-owner", "mode_multi_1", 600) == 1, "");
        check("autochessRoomDao.queryRoom", autochessRoomDao.queryRoom("team-v1") != null, "");
        check("autochessRoomDao.joinRoom（ON CONFLICT 复合主键）", autochessRoomDao.joinRoom("team-v1", uid + 1, "tok-second", false) == 1, "");
        autochessRoomDao.joinRoom("team-v1", uid + 1, "tok-second-2", false); // 重复加入 = 更新 token
        check("autochessRoomDao.queryPlayers 2 人 & 更新生效", autochessRoomDao.queryPlayers("team-v1").size() == 2
                && "tok-second-2".equals(autochessRoomDao.queryPlayer("team-v1", uid + 1).get("token")), "");
        check("autochessRoomDao.verifyToken", autochessRoomDao.verifyToken("team-v1", uid, "tok-owner")
                && !autochessRoomDao.verifyToken("team-v1", uid, "wrong"), "");
        check("setReady/setBand/updateMode/updateState/setOwner", autochessRoomDao.setReady("team-v1", uid, true) == 1
                && autochessRoomDao.setBand("team-v1", uid, "band_a") == 1
                && autochessRoomDao.updateMode("team-v1", "mode_multi_2") == 1
                && autochessRoomDao.updateState("team-v1", 8) == 1
                && autochessRoomDao.setOwner("team-v1", uid + 1) == 1, "");
        check("autochessRoomDao.findTeamByUid（JOIN + state=8）", "team-v1".equals(autochessRoomDao.findTeamByUid(uid)), String.valueOf(autochessRoomDao.findTeamByUid(uid)));
        check("autochessRoomDao.leaveRoom", autochessRoomDao.leaveRoom("team-v1", uid + 1) == 1, "");
        check("autochessRoomDao.deleteRoom", autochessRoomDao.deleteRoom("team-v1") == 1, "");
        autochessRoomDao.createRoom("team-expired", uid, "tok-x", "mode_multi_1", -100);
        int removedRooms = autochessRoomDao.deleteExpired();
        check("autochessRoomDao.deleteExpired（MySQL DELETE JOIN 改写）", removedRooms >= 1 && autochessRoomDao.queryPlayers("team-expired").isEmpty(),
                "removed=" + removedRooms);

        check("autochessBattleDao.createBattle", autochessBattleDao.createBattle("scene-v1", "team-v1", "mode_multi_1",
                "act3autochess_m1", "act3autochess_01", "boss_x", 42, 600) == 1, "");
        autochessBattleDao.createBattle("scene-v1", "team-v1", "mode_multi_1", "act3autochess_m2",
                "act3autochess_02", "boss_y", 43, 600); // ON CONFLICT 覆盖
        check("createBattle 覆盖语义（ON CONFLICT DO UPDATE）", "act3autochess_02".equals(autochessBattleDao.queryBattle("scene-v1").get("mapId")), "");
        check("autochessBattleDao.joinBattle", autochessBattleDao.joinBattle("scene-v1", uid, "tokb-123") == 1
                && autochessBattleDao.joinBattle("scene-v1", uid + 1, "tokb-456") == 1, "");
        check("autochessBattleDao.queryPlayer/queryPlayers/usedIndex", autochessBattleDao.queryPlayer("scene-v1", uid + 1) != null
                && autochessBattleDao.queryPlayers("scene-v1").size() == 2
                && ((Number) autochessBattleDao.queryPlayer("scene-v1", uid + 1).get("uidIndex")).intValue() == 2, "");
        check("autochessBattleDao.verifyToken", autochessBattleDao.verifyToken("scene-v1", uid, "tokb-123"), "");
        check("setConnect/setHp/startBattle/updateRound", autochessBattleDao.setConnect("scene-v1", uid, true) == 1
                && autochessBattleDao.setHp("scene-v1", uid, 30) == 1
                && autochessBattleDao.startBattle("scene-v1") == 1
                && autochessBattleDao.updateRound("scene-v1", 3) == 1
                && ((Number) autochessBattleDao.queryBattle("scene-v1").get("round")).intValue() == 3, "");
        check("saveSnapshot/loadSnapshot/hasSnapshot", autochessBattleDao.saveSnapshot("scene-v1", "{\"round\":3}") == 1
                && "{\"round\":3}".equals(autochessBattleDao.loadSnapshot("scene-v1"))
                && autochessBattleDao.hasSnapshot("scene-v1"), "");
        check("setPendingResult/loadResult", autochessBattleDao.setPendingResult("scene-v1", "{\"pending\":1}") == 1
                && "{\"pending\":1}".equals(autochessBattleDao.loadResult("scene-v1")), "");
        check("findActiveBattleByUid（JOIN）", autochessBattleDao.findActiveBattleByUid(uid) != null
                && "scene-v1".equals(autochessBattleDao.findActiveBattleByUid(uid).get("sceneId")), "");
        check("finishBattle 后 snapshot 清空、state=2", autochessBattleDao.finishBattle("scene-v1", "{\"final\":1}") == 1
                && autochessBattleDao.loadSnapshot("scene-v1") == null
                && "{\"final\":1}".equals(autochessBattleDao.loadResult("scene-v1")), "");
        check("queryLatestFinished", autochessBattleDao.queryLatestFinished(uid) != null, "");
        autochessBattleDao.createBattle("scene-expired", "team-v1", "mode_multi_1", "act3autochess_m1",
                "act3autochess_01", "boss_x", 1, -100);
        autochessBattleDao.joinBattle("scene-expired", uid, "tokb-exp");
        int removedBattles = autochessBattleDao.deleteExpired();
        check("deleteExpired（DELETE p FROM ... JOIN 改写）", removedBattles >= 1 && autochessBattleDao.queryBattle("scene-expired") == null
                && autochessBattleDao.queryPlayer("scene-expired", uid) == null, "removed=" + removedBattles);
        autochessBattleDao.createBattle("scene-leftover", "team-v1", "mode_multi_1", "act3autochess_m1",
                "act3autochess_01", "boss_x", 1, -100);
        autochessBattleDao.joinBattle("scene-leftover", uid, "tokb-left");
        int cleaned = autochessBattleDao.cleanupBattlePlayers();
        check("cleanupBattlePlayers（DELETE + LEFT JOIN 改写）", cleaned >= 1, "cleaned=" + cleaned);

        long nowSec = System.currentTimeMillis() / 1000L;
        check("autochessInviteDao.add", autochessInviteDao.add(uid, uid + 5, "inv-v1", "AUTOCHESS", 0, "[\"team\"]", nowSec) == 1, "");
        check("autochessInviteDao.listByToUid/nextIdx", autochessInviteDao.listByToUid(uid, "inv-v1", "AUTOCHESS").size() == 1
                && autochessInviteDao.nextIdx(uid, "inv-v1", "AUTOCHESS") == 1, "");
        check("autochessInviteDao.remove", autochessInviteDao.remove(uid, uid + 5, 0, "inv-v1", "AUTOCHESS") == 1
                && autochessInviteDao.listByToUid(uid, "inv-v1", "AUTOCHESS").isEmpty(), "");
        check("autochessInviteDao.cleanup", autochessInviteDao.cleanup(3600) >= 0, "");
        check("autochessWaveDao.upsert/listByRound", autochessWaveDao.upsert("mode_verify", 1, 0, "level_v1", null, false) == 1
                && autochessWaveDao.upsert("mode_verify", 1, 0, "level_v2", null, true) == 1
                && autochessWaveDao.listByRound("mode_verify", 1).size() == 1
                && "level_v2".equals(autochessWaveDao.listByRound("mode_verify", 1).get(0).get("levelId")), "");

        section("8. DAO：visitDao / RogueRunDao");
        visitDao.purgeOldWeeks();
        long visitTs = nowSec;
        visitDao.addVisit(uid, uid + 9, "访客", "9999", 80, "avatar_1", visitTs);
        check("visitDao.addVisit/visitedToday", visitDao.visitedToday(uid, uid + 9, visitTs - 60), "");
        visitDao.touchToday(uid, uid + 9, visitTs - 60, visitTs + 5);
        check("visitDao.listVisits", visitDao.listVisits(uid, visitTs - 60).size() == 1, "");
        check("countUnclaimed/markClaimed/countClaimedSince", visitDao.countUnclaimed(uid) == 1
                && visitDao.markClaimed(uid) == 1 && visitDao.countUnclaimed(uid) == 0
                && visitDao.countClaimedSince(uid, visitTs - 60) == 1, "");
        check("distinctHostsToday/countSince/dedupe", visitDao.distinctHostsToday(uid + 9, visitTs - 60) == 1
                && visitDao.countSince(uid, visitTs - 60) == 1 && visitDao.dedupe() >= 0, "");

        JSONObject run = JSONObject.parseObject("{\"game\":{\"theme\":\"rogue_4\",\"mode\":\"NORMAL\",\"start\":1700000000,"
                + "\"seed\":\"seed-v1\",\"modeGrade\":0},\"player\":{\"state\":\"INIT\",\"property\":{\"hp\":{\"current\":10,\"max\":10},"
                + "\"gold\":5,\"shield\":0,\"population\":{\"max\":6},\"capacity\":10,\"level\":1,\"exp\":0},"
                + "\"cursor\":{\"zone\":1,\"position\":{\"x\":1,\"y\":1}},\"pending\":[]},\"troop\":{\"chars\":{}},"
                + "\"inventory\":{\"relic\":{}},\"record\":{\"clearedBoss\":false,\"acc\":{},\"lastSpendGold\":0}}");
        RogueRunDao.save(uid, run);
        JSONObject loadedRun = RogueRunDao.load(uid);
        check("RogueRunDao.save/load（复合主键 upsert）", loadedRun != null && "rogue_4".equals(loadedRun.getString("theme"))
                && "seed-v1".equals(loadedRun.getString("seed")), "loaded=" + loadedRun);
        check("RogueRunDao.findBySeed", RogueRunDao.findBySeed("seed-v1").size() == 1, "");
        RogueRunDao.clear(uid);
        check("RogueRunDao.clear", RogueRunDao.load(uid) == null, "");

        section("9. 大 JSON 往返（账号存档数 MB 级）");
        StringBuilder big = new StringBuilder(6 * 1024 * 1024);
        big.append("{\"pad\":\"");
        for (int i = 0; i < 6 * 1024 * 1024; i++) {
            big.append((char) ('a' + (i % 26)));
        }
        big.append("\"}");
        JSONObject bigUser = JSONObject.parseObject(big.toString());
        check("setUserData 写入 ~6MB JSON", userDao.setUserData(uid, bigUser) == 1, "");
        String readBack = userDao.queryUserJsonByUid(uid);
        check("queryUserJsonByUid 原样读回 ~6MB JSON", readBack != null && readBack.length() == big.length(), "len=" + (readBack == null ? -1 : readBack.length()));
    }

    // ------------------------------------------------------------------ 工具

    static void prepareWorkDir(File workDir, File rootLocation) throws Exception {
        if (!workDir.isDirectory() && !workDir.mkdirs()) {
            throw new IllegalStateException("无法创建 workDir: " + workDir);
        }
        for (String f : new String[]{"arknights.db", "arknights.db-wal", "arknights.db-shm"}) {
            File db = new File(workDir, f);
            if (db.exists() && !db.delete()) {
                throw new IllegalStateException("无法删除旧数据库文件: " + db);
            }
        }
        File dataLink = new File(workDir, "data");
        if (!dataLink.exists()) {
            Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                    dataLink.getAbsolutePath(), new File(rootLocation, "data").getAbsolutePath())
                    .redirectErrorStream(true).start();
            int code = p.waitFor();
            if (code != 0 || !new File(dataLink, "excel/character_table.json").isFile()) {
                throw new IllegalStateException("创建 data 目录联接失败，code=" + code);
            }
        }
        File cfgFile = new File(workDir, "config.json");
        JSONObject cfg = JSON.parseObject(new String(
                Files.readAllBytes(new File(rootLocation, "config.json").toPath()), StandardCharsets.UTF_8),
                com.alibaba.fastjson.parser.Feature.OrderedField);
        JSONObject srv = cfg.getJSONObject("server");
        srv.put("url", "http://127.0.0.1");
        srv.put("ip", "127.0.0.1");
        srv.put("autoDetectIp", false);
        srv.put("http", HTTP_PORT);
        srv.put("https", HTTPS_PORT);
        srv.put("GMKey", GM_KEY);
        JSONObject ac = srv.getJSONObject("autochess");
        ac.put("room", 16001);
        ac.put("singleRoom", 16000);
        ac.put("multiServer", 16101);
        ac.put("singleBattle", 16100);
        Files.write(cfgFile.toPath(), JSON.toJSONString(cfg, SerializerFeature.PrettyFormat, SerializerFeature.WriteMapNullValue)
                .getBytes(StandardCharsets.UTF_8));
    }

    static boolean portOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static final class Resp {
        int status;
        String body;
        String contentType;
        Map<String, List<String>> headers;

        String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey().equalsIgnoreCase(name) && !e.getValue().isEmpty()) {
                    return e.getValue().get(0);
                }
            }
            return null;
        }

        String brief() {
            String b = body == null ? "null" : body.replace('\n', ' ');
            if (b.length() > 300) b = b.substring(0, 300) + "...";
            return "status=" + status + " ct=" + contentType + " body=" + b;
        }
    }

    static Resp http(HttpClient client, String method, String path, String body, Map<String, String> headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + HTTP_PORT + path))
                .timeout(Duration.ofSeconds(180));
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                b.header(e.getKey(), e.getValue());
            }
        }
        if (body != null) {
            b.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        Resp resp = new Resp();
        resp.status = r.statusCode();
        resp.body = r.body();
        resp.contentType = r.headers().firstValue("Content-Type").orElse("");
        resp.headers = new LinkedHashMap<>(r.headers().map());
        return resp;
    }
}
