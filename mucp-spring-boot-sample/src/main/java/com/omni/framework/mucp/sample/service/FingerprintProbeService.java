package com.omni.framework.mucp.sample.service;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.catalog.Fingerprints;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.probe.ProbeRequest;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.spec.EndpointSpec;
import com.omni.framework.mucp.url.MucpUrl;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 指纹识别页的服务端：按地址跑一次"目录解析 + 指纹探测"，把系统信息与判定依据全部摊开；
 * 识别成功后可用任意凭证建连，再用 sessionId 调任意能力。
 *
 * <p>这里不重新实现解析或探测：RESOLVE 走 {@link EndpointResolver}，PROBE 走
 * {@link com.omni.framework.mucp.probe.ProbeEngine}。本类只做三件页面需要的事：
 * ① 先做可达性检查，避免"探测器自述"把连不通的端口包装成识别成功；
 * ② 把端口规则、服务规则、来源字段与证据整理成可解释的 basis；
 * ③ 用一次性凭证建连，并把会话交给通用 invoke 接口。</p>
 */
@Service
public class FingerprintProbeService {

    private static final Map<String, String[]> CAPABILITY_PARAMS = new LinkedHashMap<String, String[]>();
    private static final List<Target> TARGETS = new ArrayList<Target>();

    static {
        CAPABILITY_PARAMS.put("fetchPage", new String[]{"url", "https://github.com"});
        CAPABILITY_PARAMS.put("query", new String[]{"sql", "SELECT 1 AS ok"});
        CAPABILITY_PARAMS.put("exec", new String[]{"command", "echo mucp-ok"});
        CAPABILITY_PARAMS.put("listMessages", new String[]{"folder", "INBOX"});

        // 全部是公开可达地址：探测只看 TCP 横幅 / HTTP 响应，不需要账号；
        // credential 是公开可试的演示凭证，页面点目标即可带密码连一次。
        TARGETS.add(new Target("web", "Web · GitHub", "https://github.com", 443,
                "公开页面，探测无需凭证", null, null, "web-basic", null));
        TARGETS.add(new Target("web", "Web · Gitee", "https://gitee.com", 443,
                "公开页面，探测无需凭证", null, null, "web-basic", null));
        TARGETS.add(new Target("web", "Web · httpbin Basic（公开账号）",
                "https://httpbin.org/basic-auth/user/passwd", 443,
                "公开 Basic 靶场：user / passwd", "user", "passwd", "web-basic", null));
        TARGETS.add(new Target("database", "Database · db4free（MariaDB）", "db4free.net:3306", 3306,
                "公共 MySQL/MariaDB 测试机；探测无需凭证，登录需自行注册", null, null, "database", null));
        TARGETS.add(new Target("database", "Database · SQLPub（MySQL 8）", "mysql.sqlpub.com:3306", 3306,
                "公共 MySQL 8 测试机；探测无需凭证，登录需自行注册", null, null, "database", null));
        TARGETS.add(new Target("database", "Database · FreeMySQL", "sql11.freemysqlhosting.net:3306", 3306,
                "公共 MySQL 5.7 测试机；探测无需凭证，登录需自行注册", null, null, "database", null));
        TARGETS.add(new Target("ssh", "SSH · REBEX 公共测试机", "test.rebex.net:22", 22,
                "公开账号：demo / password，可真实登录执行命令", "demo", "password", "ssh", null));
        TARGETS.add(new Target("mail", "Mail · REBEX IMAPS（公开账号）", "test.rebex.net:993", 993,
                "公开账号：demo / password，可真实读取 Inbox", "demo", "password", "mail", "mail.ssl.trust=*"));
        TARGETS.add(new Target("mail", "Mail · 163 IMAP", "imap.163.com:993", 993,
                "公共 IMAPS 服务，登录需自己的邮箱授权码", null, null, "mail", null));
        TARGETS.add(new Target("mail", "Mail · Outlook IMAP", "outlook.office365.com:993", 993,
                "公共 IMAPS 服务，登录需自己的邮箱账号", null, null, "mail", null));
    }

    private final MucpConfig config;
    private final MucpSessionBuilder sessionBuilder;
    private final Map<String, String> sessions = new ConcurrentHashMap<String, String>();

    public FingerprintProbeService(MucpConfig config, MucpSessionBuilder sessionBuilder) {
        this.config = config;
        this.sessionBuilder = sessionBuilder;
    }

    /** 常见公共地址清单：四类都有，端口明确，页面不写死。 */
    public Map<String, Object> targets() {
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        for (Target target : TARGETS) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("category", target.category);
            item.put("label", target.label);
            item.put("address", target.address);
            item.put("port", target.port);
            item.put("credentialHint", target.credentialHint);
            item.put("username", target.username);
            item.put("password", target.password);
            item.put("scenarioId", target.scenarioId);
            item.put("params", target.params);
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("mock", config.runtime().isMock());
        body.put("probeIds", probeIds());
        body.put("targets", items);
        return body;
    }

    /** 只探测，不建连：返回系统完整信息、认证方式与逐条判定依据。 */
    public Map<String, Object> probe(String address) {
        return resolveAndProbe(address, null, null).report;
    }

    /**
     * 识别后建连：凭证只在本次请求里注册，建完即从凭证库移除。
     * 再次探测而不是信任前端传回的结论，避免页面被篡改后连到别的型号。
     * params 是公共目标自带的可选连接参数（如 Rebex 自签证书的 mail.ssl.trust=*）。
     */
    public synchronized Map<String, Object> connect(String address, String username,
                                                     String password, String params) {
        long started = System.currentTimeMillis();
        String credentialId = "probe-" + UUID.randomUUID().toString().replace("-", "");
        String credentialRef = "vault://probe/" + credentialId;
        Resolved resolved = resolveAndProbe(address, credentialRef, parseParams(params));
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("address", address);
        body.put("probe", resolved.report);

        if (isBlank(username) || isBlank(password)) {
            return failure(body, "请输入用户名和密码", started);
        }
        if (!Boolean.TRUE.equals(resolved.report.get("reachable"))) {
            return failure(body, "连不通：" + resolved.report.get("reachError"), started);
        }
        if (!Boolean.TRUE.equals(resolved.report.get("known"))) {
            return failure(body, "未知系统：目录里没有对应型号，无法建立连接", started);
        }
        if (resolved.facts == null) {
            return failure(body, "端点解析失败，无法建立连接", started);
        }

        MucpConfig.CredentialConfig credential = new MucpConfig.CredentialConfig();
        credential.setType("PASSWORD");
        credential.setUsername(username.trim());
        credential.setSecret(password);
        config.credentialsForWrite().put(credentialId, credential);

        MucpSession session = null;
        try {
            session = sessionBuilder.build(resolved.facts);
            String sessionId = session.getSessionId();
            sessions.put(sessionId, sessionId);
            body.put("success", true);
            body.put("sessionId", sessionId);
            body.put("connector", session.getConnector());
            body.put("system", session.getSystemType());
            body.put("auth", session.getAuthScheme());
            body.put("tokenRef", session.getAuthTokenRef());
            body.put("credentialRef", credentialRef);
            body.put("capabilities", session.capabilities());
            body.put("capabilityParams", capabilityParams(session.capabilities()));
        } catch (Exception e) {
            if (session != null) {
                sessionBuilder.sessionManager().close(session.getSessionId());
                sessions.remove(session.getSessionId());
            }
            return failure(body, message(e), started);
        } finally {
            config.credentialsForWrite().remove(credentialId);
            body.put("elapsedMs", System.currentTimeMillis() - started);
        }
        return body;
    }

    /** 通用能力调用：会话 id + 任意能力名 + 任意参数，不为某个场景写死分支。 */
    public Map<String, Object> invoke(String sessionId, String capability, Map<String, String> params) {
        long started = System.currentTimeMillis();
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("sessionId", sessionId);
        body.put("capability", capability);
        try {
            if (sessions.get(sessionId) == null) {
                throw new IllegalStateException("会话不存在或已关闭：" + sessionId);
            }
            Map<String, String> safe = new LinkedHashMap<String, String>();
            if (params != null) {
                safe.putAll(params);
            }
            CapabilityInvocation invocation = sessionBuilder.session(sessionId).invoke(capability, safe);
            body.put("success", invocation.isSuccess());
            body.put("data", invocation.getData());
            body.put("error", invocation.getError());
        } catch (Exception e) {
            body.put("success", false);
            body.put("error", message(e));
        }
        body.put("elapsedMs", System.currentTimeMillis() - started);
        return body;
    }

    /** 关闭探测页建立的会话。 */
    public Map<String, Object> close(String sessionId) {
        boolean existed = sessions.remove(sessionId) != null;
        if (existed) {
            sessionBuilder.sessionManager().close(sessionId);
        }
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("closed", existed);
        return body;
    }

    // ===== 探测主体 =====

    private Resolved resolveAndProbe(String address, String credentialRef,
                                     Map<String, String> extraParams) {
        long started = System.currentTimeMillis();
        MucpCatalog catalog = config.getCatalog();
        Address parsed = parse(address);
        Map<String, Object> report = new LinkedHashMap<String, Object>();
        report.put("address", address);
        report.put("host", parsed.host);
        report.put("port", parsed.port);

        EndpointFacts facts;
        try {
            MucpUrl.Builder builder = MucpUrl.builder(parsed.host, parsed.port, parsed.path)
                    .credential(credentialRef);
            if (extraParams != null) {
                for (Map.Entry<String, String> entry : extraParams.entrySet()) {
                    builder.param(entry.getKey(), entry.getValue());
                }
            }
            MucpUrl url = builder.create();
            EndpointSpec spec = EndpointSpec.of("probe", url, null);
            facts = EndpointResolver.resolve(spec, catalog);
        } catch (Exception e) {
            report.put("success", false);
            report.put("reachable", false);
            report.put("known", false);
            report.put("canConnect", false);
            report.put("recognized", false);
            report.put("system", "未知系统");
            report.put("needsCredential", false);
            report.put("capabilities", Collections.<String>emptyList());
            report.put("error", message(e));
            report.put("basis", Arrays.asList("地址解析失败：" + message(e)));
            report.put("elapsedMs", System.currentTimeMillis() - started);
            return new Resolved(null, report);
        }

        Fingerprints.PortRule rule = catalog.fingerprints().portRule(parsed.port);
        MucpCatalog.PortBinding binding = catalog.portIndex().get(parsed.port);
        String unsupported = catalog.fingerprints().unsupportedHint(parsed.port);
        boolean mock = config.runtime().isMock();
        boolean reachable = true;
        String reachError = null;
        if (!mock) {
            try {
                checkReachable(parsed.host, parsed.port,
                        Math.min(3000, Math.max(300, config.runtime().getRequestTimeoutMs())));
            } catch (Exception e) {
                reachable = false;
                reachError = message(e);
            }
        }

        ProbeVerdict verdict = null;
        String probeError = null;
        if (reachable) {
            try {
                verdict = config.probeEngine().probe(ProbeRequest.of(facts, config.runtime()));
            } catch (Exception e) {
                probeError = message(e);
            }
        }
        EndpointFacts settled = verdict == null ? facts : facts.merge(verdict, catalog);
        String connectorId = settled.getConnectorId();
        String systemKey = settled.getSystemKey();
        boolean known = connectorId != null && catalog.system(connectorId, systemKey) != null;
        String auth = settled.getAuth();
        MucpCatalog.AuthStrategy strategy = catalog.authStrategy(auth);
        List<String> capabilities = capabilitiesOf(connectorId);
        Fingerprints.ServiceRule serviceRule = serviceRuleOf(catalog, verdict);
        /* 探测器实际看到的字符串：原样保留，不解析、不翻译、不重排。 */
        List<String> rawSignals = rawSignals(verdict);

        List<String> basis = basis(catalog, parsed, rule, binding, unsupported, verdict,
                settled, strategy, capabilities, reachable, reachError, probeError, mock,
                known, rawSignals);

        Map<String, Object> fingerprint = new LinkedHashMap<String, Object>();
        fingerprint.put("portRule", ruleMap(rule));
        fingerprint.put("portBinding", bindingMap(binding));
        fingerprint.put("serviceRule", serviceRuleMap(serviceRule));
        fingerprint.put("unsupported", unsupported);
        fingerprint.put("raw", verdict == null ? null : verdict.getEvidence());
        fingerprint.put("rawBanners", rawSignals);
        fingerprint.put("evidence", verdict == null ? null : verdict.getEvidence());
        fingerprint.put("probeIds", probeIds());

        report.put("mock", mock);
        report.put("reachable", reachable);
        report.put("reachError", reachError);
        report.put("success", reachable && probeError == null);
        report.put("known", known);
        /* 页面据此开放凭证输入：必须真的连得通且目录认得这个系统，否则不显示认证入口。 */
        report.put("canConnect", reachable && probeError == null && known && settled != null);
        report.put("recognized", verdict != null && verdict.isRecognized());
        report.put("system", known ? systemKey : "未知系统");
        report.put("connector", connectorId);
        report.put("protocol", settled.getProtocol());
        report.put("version", settled.getVersion());
        report.put("auth", auth);
        report.put("authDescription", strategy == null ? null : strategy.getDescription());
        report.put("authStrategy", strategyMap(strategy));
        report.put("mucpDriver", settled.getDriverId());
        report.put("driverClass", settled.getDriverClassName());
        report.put("homeUrl", settled.getHomeUrl());
        report.put("sources", settled.getSources());
        report.put("capabilities", capabilities);
        report.put("capabilityParams", capabilityParams(capabilities));
        report.put("needsCredential", auth != null && !auth.trim().isEmpty());
        report.put("confidence", verdict == null ? 0 : verdict.getConfidence());
        report.put("probeId", verdict == null ? null : verdict.getProbeId());
        report.put("rawFingerprint", verdict == null ? null : verdict.getEvidence());
        report.put("fingerprint", fingerprint);
        report.put("basis", basis);
        if (!reachable) {
            report.put("error", "连不通：" + reachError);
        } else if (probeError != null) {
            report.put("error", probeError.contains("NOT_REACHABLE") || probeError.contains("探测失败")
                    ? "连不通：" + probeError : "探测失败：" + probeError);
        } else if (!known) {
            report.put("error", "端口可达，但目录中没有匹配的已知系统");
        }
        report.put("elapsedMs", System.currentTimeMillis() - started);
        return new Resolved(settled, report);
    }

    /** 解析失败时没有事实对象，页面只展示错误与地址。 */

    private List<String> basis(MucpCatalog catalog, Address parsed, Fingerprints.PortRule rule,
                               MucpCatalog.PortBinding binding, String unsupported, ProbeVerdict verdict,
                               EndpointFacts facts, MucpCatalog.AuthStrategy strategy,
                               List<String> capabilities, boolean reachable, String reachError,
                               String probeError, boolean mock, boolean known,
                               List<String> rawSignals) {
        List<String> out = new ArrayList<String>();
        out.add("① 地址拆出 host=" + parsed.host + "、port=" + parsed.port
                + (parsed.path == null ? "" : "、path=" + parsed.path));
        if (rule != null) {
            out.add("② 端口 " + parsed.port + " 命中指纹规则 " + rule.getName()
                    + "：connector=" + rule.getConnector() + "，system=" + rule.getSystem()
                    + "，protocol=" + rule.getProtocol() + "，confidence=" + rule.getConfidence());
        } else if (binding != null) {
            out.add("② 端口 " + parsed.port + " 由目录端口索引归属 "
                    + binding.getConnectorId() + "/" + binding.getSystemKey()
                    + "（该端口未被多个型号占用）");
        } else {
            out.add("② 端口 " + parsed.port + " 没有命中端口规则或端口索引");
        }
        if (unsupported != null) {
            out.add("目录把该端口标记为未支持服务：" + unsupported);
        }
        if (rawSignals.isEmpty()) {
            out.add("③ 原始指纹：探测器没有拿到横幅 / 响应头原文（服务不主动发或端口不可达）；"
                    + "只按端口规则判定，置信度会明显降低");
        } else {
            for (int i = 0; i < rawSignals.size(); i++) {
                out.add("③ 原始指纹 #" + (i + 1) + "（原样）：" + rawSignals.get(i));
            }
        }
        Fingerprints.ServiceRule service = serviceRuleOf(catalog, verdict);
        if (service != null) {
            out.add("④ 原始字符串命中服务规则 " + service.getName()
                    + "：regex=" + service.getBanner() + "，system=" + service.getSystem()
                    + "，confidence=" + service.getConfidence());
        }
        if (verdict != null) {
            out.add("⑤ 探测器 " + verdict.getProbeId() + " 给出 system=" + verdict.getSystemKey()
                    + "、protocol=" + verdict.getProtocol() + "、confidence=" + verdict.getConfidence()
                    + "；证据：" + verdict.getEvidence());
            int confidence = verdict.getConfidence();
            out.add("⑥ 置信度阈值：" + confidence + " → "
                    + (confidence >= ProbeVerdict.ADOPT_CONFIDENCE
                        ? "≥70，允许改判 connector / system"
                        : (confidence >= ProbeVerdict.PATCH_CONFIDENCE
                            ? "30–69，只补版本 / 首页，不改判归属"
                            : "<30，不参与归属判定")));
        } else if (probeError != null) {
            out.add("⑤ 探测未产出结论：" + probeError
                    + (probeError.contains("NOT_REACHABLE") ? "；协议层连不通" : ""));
        }
        if (facts != null && facts.getConnectorId() != null) {
            out.add("⑦ 目录 connectors." + facts.getConnectorId() + ".systems." + facts.getSystemKey()
                    + "：protocol=" + facts.getProtocol() + "，auth=" + facts.getAuth()
                    + "，mucpDriver=" + facts.getDriverId()
                    + (facts.getDriverClassName() == null ? "" : "，driverClass=" + facts.getDriverClassName()));
        }
        if (facts != null && facts.getSources() != null && !facts.getSources().isEmpty()) {
            out.add("⑧ 生效字段来源：" + facts.getSources());
        }
        String basisAuth = facts == null ? null : facts.getAuth();
        out.add("⑨ 目录校验：" + (facts == null ? "无有效事实" : facts.getConnectorId() + "/" + facts.getSystemKey())
                + (known ? " 是已知系统，允许继续认证" : " 未知系统，不开放凭证输入"));
        if (strategy != null) {
            out.add("⑩ 认证方式 " + strategy.getId() + "：template=" + strategy.getTemplate()
                    + "，" + strategy.getDescription()
                    + (basisAuth == null || basisAuth.trim().isEmpty()
                        ? "；该端点无需凭证" : "；建连需要用户名/凭证"));
        }
        if (!capabilities.isEmpty()) {
            out.add("连接器 " + (facts == null ? "?" : facts.getConnectorId())
                    + " 声明能力：" + capabilities);
        }
        if (mock) {
            out.add("mock=true：未实际联网，探测器返回模拟证据");
        } else if (reachable) {
            out.add("TCP " + parsed.host + ":" + parsed.port + " 可达，探测证据参与判定");
        } else {
            out.add("TCP " + parsed.host + ":" + parsed.port + " 连不通：" + reachError
                    + "；系统信息仅来自目录推测，不代表已建立连接");
        }
        return out;
    }

    /** 合并后的证据串按探测器逐段拆开；每一段都是探测器原话，不做改写。 */
    private static List<String> rawSignals(ProbeVerdict verdict) {
        List<String> out = new ArrayList<String>();
        if (verdict == null || verdict.getEvidence() == null) {
            return out;
        }
        String[] parts = verdict.getEvidence().split("\\s+\\|\\s+");
        for (String part : parts) {
            if (part != null && !part.trim().isEmpty()) {
                out.add(part);
            }
        }
        return out;
    }

    private Fingerprints.ServiceRule serviceRuleOf(MucpCatalog catalog, ProbeVerdict verdict) {
        if (verdict == null || verdict.getEvidence() == null) {
            return null;
        }
        String evidence = verdict.getEvidence();
        int at = evidence.indexOf("banner=");
        if (at < 0) {
            return null;
        }
        String banner = evidence.substring(at + 7);
        int pipe = banner.indexOf('|');
        return catalog.fingerprints().matchService(pipe < 0 ? banner : banner.substring(0, pipe),
                Collections.<String, String>emptyMap());
    }

    private List<String> capabilitiesOf(String connectorId) {
        ConnectorRegistry registry = config.connectorRegistry();
        Connector connector = connectorId == null ? null : registry.get(connectorId);
        return connector == null ? Collections.<String>emptyList()
                : new ArrayList<String>(connector.capabilities());
    }

    private List<String> probeIds() {
        if (!(config.probeEngine() instanceof com.omni.framework.mucp.probe.DefaultProbeEngine)) {
            return Collections.emptyList();
        }
        return ((com.omni.framework.mucp.probe.DefaultProbeEngine) config.probeEngine()).probeIds();
    }

    private static void checkReachable(String host, int port, int timeout) throws Exception {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeout);
        } catch (IOException e) {
            throw new IllegalStateException(host + ":" + port + " 无法建立 TCP 连接（"
                    + e.getClass().getSimpleName() + "）", e);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 幂等关闭
            }
        }
    }

    private static Address parse(String address) {
        if (isBlank(address)) {
            throw new IllegalArgumentException("地址不能为空");
        }
        String value = address.trim();
        MucpUrl parsed = MucpUrl.parse(value);
        Integer port = parsed.getPort();
        if (port == null) {
            String lower = value.toLowerCase();
            if (lower.startsWith("https://")) {
                port = 443;
            } else if (lower.startsWith("http://")) {
                port = 80;
            } else {
                throw new IllegalArgumentException("地址缺少端口，请写 host:port: " + value);
            }
        }
        return new Address(parsed.getHost(), port, parsed.getPath());
    }

    private static Map<String, Object> ruleMap(Fingerprints.PortRule rule) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        if (rule == null) {
            return item;
        }
        item.put("name", rule.getName());
        item.put("port", rule.getPort());
        item.put("portMin", rule.getPortMin());
        item.put("portMax", rule.getPortMax());
        item.put("connector", rule.getConnector());
        item.put("system", rule.getSystem());
        item.put("protocol", rule.getProtocol());
        item.put("confidence", rule.getConfidence());
        return item;
    }

    private static Map<String, Object> bindingMap(MucpCatalog.PortBinding binding) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        if (binding == null) {
            return item;
        }
        item.put("connector", binding.getConnectorId());
        item.put("system", binding.getSystemKey());
        item.put("protocol", binding.getProtocol());
        return item;
    }

    private static Map<String, Object> serviceRuleMap(Fingerprints.ServiceRule rule) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        if (rule == null) {
            return item;
        }
        item.put("name", rule.getName());
        item.put("banner", rule.getBanner());
        item.put("headers", rule.getHeaders());
        item.put("connector", rule.getConnector());
        item.put("system", rule.getSystem());
        item.put("protocol", rule.getProtocol());
        item.put("versionRegex", rule.getVersionRegex());
        item.put("confidence", rule.getConfidence());
        return item;
    }

    private static Map<String, Object> strategyMap(MucpCatalog.AuthStrategy strategy) {
        Map<String, Object> item = new LinkedHashMap<String, Object>();
        if (strategy == null) {
            return item;
        }
        item.put("id", strategy.getId());
        item.put("template", strategy.getTemplate());
        item.put("className", strategy.getClassName());
        item.put("description", strategy.getDescription());
        item.put("options", strategy.getOptions());
        item.put("fields", strategy.getFields());
        item.put("headers", strategy.getHeaders());
        item.put("source", strategy.getSource());
        return item;
    }

    private static Map<String, String[]> capabilityParams(List<String> capabilities) {
        Map<String, String[]> item = new LinkedHashMap<String, String[]>();
        for (String capability : capabilities) {
            String[] sample = CAPABILITY_PARAMS.get(capability);
            item.put(capability, sample == null ? new String[]{"param", ""} : sample);
        }
        return item;
    }

    private static Map<String, Object> failure(Map<String, Object> body, String error, long started) {
        body.put("success", false);
        body.put("error", error);
        body.put("elapsedMs", System.currentTimeMillis() - started);
        return body;
    }

    private static String message(Throwable e) {
        if (e instanceof MucpException) {
            MucpException mucp = (MucpException) e;
            return mucp.getCode() + ": " + mucp.getMessage();
        }
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /** 公共目标自带的连接参数：key=value&key=value，解析后写进端点事实，再做完整解析。 */
    private static Map<String, String> parseParams(String raw) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (isBlank(raw)) {
            return out;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) { continue; }
            String key = pair.substring(0, eq).trim();
            if (!key.isEmpty()) {
                out.put(key, pair.substring(eq + 1).trim());
            }
        }
        return out;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /** 探测结果 + 携带一次性凭证引用的事实，建连时直接用，不重复推断。 */
    private static final class Resolved {
        private final EndpointFacts facts;
        private final Map<String, Object> report;

        private Resolved(EndpointFacts facts, Map<String, Object> report) {
            this.facts = facts;
            this.report = report;
        }
    }

    /** 地址只拆 host / port / path，不查目录、不猜协议。 */
    private static final class Address {
        private final String host;
        private final int port;
        private final String path;

        private Address(String host, int port, String path) {
            this.host = host;
            this.port = port;
            this.path = path;
        }
    }

    /** 公共目标：静态清单，页面只读。凭证是可公开试用的演示账号，不是任何用户自己的密钥。 */
    private static final class Target {
        private final String category;
        private final String label;
        private final String address;
        private final int port;
        private final String credentialHint;
        private final String username;
        private final String password;
        private final String scenarioId;
        private final String params;

        private Target(String category, String label, String address, int port,
                       String credentialHint, String username, String password,
                       String scenarioId, String params) {
            this.category = category;
            this.label = label;
            this.address = address;
            this.port = port;
            this.credentialHint = credentialHint;
            this.username = username;
            this.password = password;
            this.scenarioId = scenarioId;
            this.params = params;
        }
    }
}
