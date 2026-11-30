package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.util.JsonUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 从 classpath 加载连接器分发清单（manifests/&lt;id&gt;.json）。 */
public final class ManifestLoader {

    private static final Map<String, ConnectorManifest> CACHE = new ConcurrentHashMap<String, ConnectorManifest>();

    private ManifestLoader() {
    }

    public static ConnectorManifest load(String connectorId) {
        ConnectorManifest cached = CACHE.get(connectorId);
        if (cached != null) {
            return cached;
        }
        String resource = "/manifests/" + connectorId + ".json";
        InputStream in = ManifestLoader.class.getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalStateException("连接器清单资源不存在: " + resource);
        }
        try {
            String json = readAll(in);
            ConnectorManifest manifest = JsonUtil.read(json, ConnectorManifest.class);
            manifest.validate();
            CACHE.put(connectorId, manifest);
            return manifest;
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // 关闭失败不影响加载结果
            }
        }
    }

    private static String readAll(InputStream in) throws IllegalStateException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取连接器清单失败", e);
        }
    }
}
