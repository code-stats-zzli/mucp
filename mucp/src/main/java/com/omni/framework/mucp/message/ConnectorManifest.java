package com.omni.framework.mucp.message;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** 连接器分发清单（schemas/connector-manifest.schema.json）。 */
public class ConnectorManifest {

    private static final Pattern ID = Pattern.compile("^[a-z][a-z0-9-]{1,63}$");
    private static final Pattern VERSION = Pattern.compile("^\\d+\\.\\d+\\.\\d+(?:-[0-9A-Za-z.-]+)?$");
    private static final Pattern SHA256 = Pattern.compile("^[a-fA-F0-9]{64}$");
    private static final List<String> ALLOWED_PERMISSIONS = Arrays.asList(
            "network", "file-read", "file-write", "command", "credential-inject");

    private String id;
    private String version;
    private String name;
    private String description;
    private List<String> protocols = new ArrayList<String>();
    private List<String> systemTypes = new ArrayList<String>();
    private String entry;
    private List<Dependency> dependencies = new ArrayList<Dependency>();
    private String sha256;
    private String signature;
    private String signer;
    private String downloadUrl;
    private List<String> permissions = new ArrayList<String>();
    private List<String> capabilityHint = new ArrayList<String>();
    private List<String> highRiskOperations = new ArrayList<String>();
    private String minRuntimeVersion;

    /** 清单自身字段合法性校验（完整性/签名校验在 IntegrityVerifier 中执行）。 */
    public void validate() {
        if (id == null || !ID.matcher(id).matches()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "manifest.id 非法: " + id);
        }
        if (version == null || !VERSION.matcher(version).matches()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "manifest.version 非法: " + version);
        }
        if (protocols == null || protocols.isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "manifest.protocols 不能为空");
        }
        if (systemTypes == null || systemTypes.isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "manifest.systemTypes 不能为空");
        }
        if (entry == null || entry.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "manifest.entry 不能为空");
        }
        if (sha256 == null || !SHA256.matcher(sha256).matches()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, "manifest.sha256 非法");
        }
        if (signature == null || signature.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, "manifest.signature 缺失");
        }
        if (permissions == null || permissions.isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED, "manifest.permissions 不能为空");
        }
        for (String permission : permissions) {
            if (!ALLOWED_PERMISSIONS.contains(permission)) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                        "manifest 声明了未知权限: " + permission);
            }
        }
    }

    /**
     * 校验载荷：sha256 与 signature 都基于该内容计算，任何声明字段被篡改都会导致校验失败。
     * 载荷不含 sha256/signature 自身，避免自引用。
     */
    public String signedContent() {
        return id + "|" + version + "|" + entry + "|" + join(protocols) + "|" + join(systemTypes)
                + "|" + join(permissions);
    }

    private static String join(List<String> values) {
        return values == null ? "" : String.join(",", values);
    }

    public static class Dependency {
        private String name;
        private String version;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public List<String> getProtocols() {
        return protocols;
    }

    public void setProtocols(List<String> protocols) {
        this.protocols = protocols;
    }

    public List<String> getSystemTypes() {
        return systemTypes;
    }

    public void setSystemTypes(List<String> systemTypes) {
        this.systemTypes = systemTypes;
    }

    public String getEntry() {
        return entry;
    }

    public void setEntry(String entry) {
        this.entry = entry;
    }

    public List<Dependency> getDependencies() {
        return dependencies;
    }

    public void setDependencies(List<Dependency> dependencies) {
        this.dependencies = dependencies;
    }

    public String getSha256() {
        return sha256;
    }

    public void setSha256(String sha256) {
        this.sha256 = sha256;
    }

    public String getSignature() {
        return signature;
    }

    public void setSignature(String signature) {
        this.signature = signature;
    }

    public String getSigner() {
        return signer;
    }

    public void setSigner(String signer) {
        this.signer = signer;
    }

    public String getDownloadUrl() {
        return downloadUrl;
    }

    public void setDownloadUrl(String downloadUrl) {
        this.downloadUrl = downloadUrl;
    }

    public List<String> getPermissions() {
        return permissions;
    }

    public void setPermissions(List<String> permissions) {
        this.permissions = permissions;
    }

    public List<String> getCapabilityHint() {
        return capabilityHint;
    }

    public void setCapabilityHint(List<String> capabilityHint) {
        this.capabilityHint = capabilityHint;
    }

    public List<String> getHighRiskOperations() {
        return highRiskOperations;
    }

    public void setHighRiskOperations(List<String> highRiskOperations) {
        this.highRiskOperations = highRiskOperations;
    }

    public String getMinRuntimeVersion() {
        return minRuntimeVersion;
    }

    public void setMinRuntimeVersion(String minRuntimeVersion) {
        this.minRuntimeVersion = minRuntimeVersion;
    }
}
