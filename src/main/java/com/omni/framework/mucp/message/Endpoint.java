package com.omni.framework.mucp.message;

/** 目标端点（host + port），不可变值对象。 */
public final class Endpoint {

    private final String host;
    private final int port;

    private Endpoint(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public static Endpoint of(String host, int port) {
        if (host == null || host.trim().isEmpty()) {
            throw new IllegalArgumentException("host 不能为空");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port 必须在 1-65535 之间");
        }
        return new Endpoint(host.trim(), port);
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    @Override
    public String toString() {
        return host + ":" + port;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Endpoint)) {
            return false;
        }
        Endpoint other = (Endpoint) o;
        return port == other.port && host.equalsIgnoreCase(other.host);
    }

    @Override
    public int hashCode() {
        return 31 * host.toLowerCase().hashCode() + port;
    }
}
