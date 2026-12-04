package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.catalog.Fingerprints;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内置 TCP 指纹探测器：连上去抓服务主动横幅（SSH 问候、MySQL 握手包、SMTP/IMAP 问候），
 * 用目录里的服务规则匹配型号与版本。
 *
 * <p>这是"探测"最基础也最有效的一层：端口只是猜测，横幅才是证据。抓不到横幅
 * （如 Redis 要客户端先发命令）时退回端口规则，置信度明显降低，避免把猜测当结论。</p>
 *
 * <p>HTTP 类端口不在这里探测——由 Web 连接器发真实请求看状态码与响应头，信息更准。</p>
 */
public final class TcpFingerprintProbe implements Probe {

    private static final int BANNER_LIMIT = 512;
    private static final int READ_TIMEOUT_MS = 800;

    private final Fingerprints fingerprints;

    public TcpFingerprintProbe(Fingerprints fingerprints) {
        this.fingerprints = fingerprints;
    }

    @Override
    public String id() {
        return "tcp-fingerprint";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public boolean supports(ProbeRequest request) {
        if (request.mock() || request.url().getPort() == null) {
            return false;
        }
        Fingerprints.PortRule rule = fingerprints.portRule(request.url().getPort());
        return rule == null || !isHttp(rule.getProtocol());
    }

    @Override
    public SystemDescriptor probe(ProbeRequest request) throws MucpException {
        long started = System.currentTimeMillis();
        String host = request.url().getHost();
        int port = request.url().getPort();
        String banner = readBanner(host, port, request.timeoutMs());

        Fingerprints.ServiceRule service = banner.isEmpty() ? null
                : fingerprints.matchService(banner, Collections.<String, String>emptyMap());
        Fingerprints.PortRule portRule = fingerprints.portRule(port);

        if (service == null && portRule == null) {
            return null;
        }

        SystemDescriptor descriptor = new SystemDescriptor();
        descriptor.setProbeId(id());
        descriptor.setElapsedMs(System.currentTimeMillis() - started);
        descriptor.setNeedsCredential(Boolean.TRUE);
        if (!banner.isEmpty()) {
            descriptor.setBanner(banner);
            descriptor.setEvidence("banner=" + banner);
        }

        if (service != null) {
            descriptor.setSystemType(service.getSystem());
            descriptor.setProtocol(service.getProtocol());
            descriptor.setConnector(service.getConnector());
            descriptor.setConfidence(service.getConfidence());
            String version = extractVersion(service.getVersionRegex(), banner);
            if (version != null) {
                descriptor.attribute("version", version);
            }
            descriptor.attribute("rule", service.getName());
            return descriptor;
        }

        // 有端口归属但没有服务证据：可以给型号，置信度必须低于"抓到了横幅"的情况
        descriptor.setSystemType(portRule.getSystem());
        descriptor.setProtocol(portRule.getProtocol());
        descriptor.setConnector(portRule.getConnector());
        descriptor.setConfidence(Math.min(portRule.getConfidence(), 55));
        descriptor.setEvidence("port=" + port + (banner.isEmpty() ? "(no banner)" : ""));
        descriptor.attribute("rule", portRule.getName());
        return descriptor;
    }

    private static boolean isHttp(String protocol) {
        return protocol != null && protocol.toLowerCase().contains("http");
    }

    /** 读取服务主动发送的横幅；连不上直接报"端点不可达"，连上但没横幅返回空串。 */
    private String readBanner(String host, int port, int timeoutMs) throws MucpException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(Math.min(timeoutMs, READ_TIMEOUT_MS));
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[128];
            try {
                int n;
                while (buf.size() < BANNER_LIMIT && (n = in.read(chunk)) != -1) {
                    buf.write(chunk, 0, n);
                }
            } catch (SocketTimeoutException ignored) {
                // 服务不主动说话（Redis / 部分数据库）：保留已读到的字节，按端口规则判定
            }
            return printable(new String(buf.toByteArray(), StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "TCP 探测失败: " + host + ":" + port, e);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 幂等关闭
            }
        }
    }

    /** 只保留可打印字符：二进制握手包里的版本串仍然可读，控制字符不进入日志与 URL。 */
    private static String printable(String raw) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                if (text.length() > 0 && text.charAt(text.length() - 1) != ' ') {
                    text.append(' ');
                }
            } else if (c >= 0x20 && c <= 0x7E) {
                text.append(c);
            }
        }
        String value = text.toString().trim();
        return value.length() > 160 ? value.substring(0, 160) : value;
    }

    private static String extractVersion(String regex, String banner) {
        if (regex == null || regex.trim().isEmpty() || banner.isEmpty()) {
            return null;
        }
        try {
            Matcher matcher = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(banner);
            if (!matcher.find()) {
                return null;
            }
            return matcher.groupCount() >= 1 ? matcher.group(1) : matcher.group();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
