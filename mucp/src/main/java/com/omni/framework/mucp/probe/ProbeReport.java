package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.ArrayList;
import java.util.List;

/**
 * 探测结论的 URL 承载：把 {@link SystemDescriptor} 写进 URL 参数段，下游从 URL 读回。
 *
 * <p>URL 是整条链路唯一的传输格式，探测"补充或修正 URL 上的信息"就包括结论本身。
 * 这样驱动、连接器、会话记录、诊断接口拿到的都是同一份探测结论，
 * 不需要额外的上下文对象在方法间传递，也不会出现"探测完只打了一行日志"的情况。</p>
 */
public final class ProbeReport {

    public static final String P_PROBE = "probeId";
    public static final String P_CONFIDENCE = "probeConfidence";
    public static final String P_PROTOCOL = "probeProtocol";
    public static final String P_EVIDENCE = "probeEvidence";
    public static final String P_VERSION = "probeVersion";
    public static final String P_NEEDS_CREDENTIAL = "probeNeedsCredential";
    public static final String P_CAPABILITIES = "probeCapabilities";

    private ProbeReport() {
    }

    /** 把结论写进 URL 参数段；已有值被本次结论覆盖，结论为空的字段不写。 */
    public static MucpUrl apply(MucpUrl url, SystemDescriptor descriptor) {
        if (url == null || descriptor == null) {
            return url;
        }
        MucpUrl next = url
                .withParam(P_PROBE, descriptor.getProbeId())
                .withParam(P_CONFIDENCE, descriptor.getConfidence() == null
                        ? null : String.valueOf(descriptor.getConfidence()))
                .withParam(P_PROTOCOL, descriptor.getProtocol())
                .withParam(P_EVIDENCE, sanitize(descriptor.getEvidence()))
                .withParam(P_VERSION, descriptor.attribute("version"))
                .withParam(P_NEEDS_CREDENTIAL, descriptor.getNeedsCredential() == null
                        ? null : String.valueOf(descriptor.getNeedsCredential()))
                .withParam(P_CAPABILITIES, join(descriptor.getCapabilityHint()));
        return next;
    }

    /** 从 URL 参数段还原探测结论；没有探测信息时返回 {@code null}。 */
    public static SystemDescriptor read(MucpUrl url) {
        if (url == null || url.param(P_PROBE) == null) {
            return null;
        }
        SystemDescriptor descriptor = new SystemDescriptor();
        descriptor.setSystemType(url.getSystemType());
        descriptor.setConnector(url.getConnectorId());
        descriptor.setProbeId(url.param(P_PROBE));
        descriptor.setProtocol(url.param(P_PROTOCOL));
        descriptor.setEvidence(url.param(P_EVIDENCE));
        descriptor.setBanner(url.param(P_EVIDENCE));
        descriptor.setConfidence(integer(url.param(P_CONFIDENCE)));
        descriptor.setNeedsCredential(Boolean.valueOf(url.param(P_NEEDS_CREDENTIAL, "true")));
        descriptor.setHomeUrl(url.getHomeUrl());
        descriptor.attribute("version", url.param(P_VERSION));
        descriptor.setCapabilityHint(split(url.param(P_CAPABILITIES)));
        return descriptor;
    }

    public static boolean present(MucpUrl url) {
        return url != null && url.param(P_PROBE) != null;
    }

    /** 证据会进 URL，去掉分隔符并截断，避免把 URL 结构写坏。 */
    private static String sanitize(String evidence) {
        if (evidence == null) {
            return null;
        }
        String value = evidence.replace('&', '/').replace('?', '/').replace('#', '/').trim();
        return value.length() > 200 ? value.substring(0, 200) : value;
    }

    private static String join(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        StringBuilder joined = new StringBuilder();
        for (String value : values) {
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append(',');
            }
            joined.append(value.trim());
        }
        return joined.length() == 0 ? null : joined.toString();
    }

    private static List<String> split(String value) {
        List<String> values = new ArrayList<String>();
        if (value == null || value.trim().isEmpty()) {
            return values;
        }
        for (String item : value.split(",")) {
            if (!item.trim().isEmpty()) {
                values.add(item.trim());
            }
        }
        return values;
    }

    private static Integer integer(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
