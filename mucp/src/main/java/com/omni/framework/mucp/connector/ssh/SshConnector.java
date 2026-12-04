package com.omni.framework.mucp.connector.ssh;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import com.omni.framework.mucp.auth.AuthRequest;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.support.AbstractConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.url.MucpUrl;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** SSH 连接器：统一能力层，提供 exec 命令执行能力；连接与授权由 MucpDriver 负责。 */
public class SshConnector extends AbstractConnector {

    public SshConnector() {
        super("ssh-connector");
    }

    @Override
    public String id() {
        return "ssh-connector";
    }

    @Override
    public ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        return verdict(facts == null || facts.getSystemKey() == null ? "unknown" : facts.getSystemKey(),
                facts == null || facts.getProtocol() == null ? "ssh" : facts.getProtocol(),
                mock() ? "SSH-2.0-MUCP-Mock" : "SSH-2.0 (tcp probe)",
                AbstractConnector.SELF_CONFIDENCE);
    }

    @Override
    protected String validate(String capability, Map<String, String> params) {
        if ("exec".equals(capability)) {
            String command = params.get("command");
            if (command == null || command.trim().isEmpty()) {
                return "缺少 command 参数";
            }
        }
        return null;
    }

    @Override
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params, AuthRequest request)
            throws MucpException {
        String command = params.get("command");
        Map<String, Object> data = new LinkedHashMap<String, Object>();
        data.put("command", command);
        if (mock()) {
            data.put("stdout", "mock output for: " + command + "\n");
            data.put("stderr", "");
            data.put("exitCode", 0);
            data.put("mock", true);
            return CapabilityInvocation.ok(capability, data);
        }
        Session session = (Session) connection.nativeHandle();
        if (session == null || !session.isConnected()) {
            return CapabilityInvocation.fail(capability, "SSH 会话未建立或已断开");
        }
        ChannelExec channel = null;
        try {
            channel = (ChannelExec) session.openChannel("exec");
            channel.setCommand(command);
            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();
            channel.setOutputStream(stdout);
            channel.setErrStream(stderr);
            channel.connect(timeoutMs());
            while (!channel.isClosed()) {
                Thread.sleep(50);
            }
            data.put("stdout", stdout.toString("UTF-8"));
            data.put("stderr", stderr.toString("UTF-8"));
            data.put("exitCode", channel.getExitStatus());
            data.put("mock", false);
            return CapabilityInvocation.ok(capability, data);
        } catch (JSchException e) {
            return CapabilityInvocation.fail(capability, "SSH 命令执行失败: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return CapabilityInvocation.fail(capability, "SSH 命令执行被中断");
        } catch (java.io.IOException e) {
            return CapabilityInvocation.fail(capability, "SSH 输出读取失败: " + e.getMessage());
        } finally {
            if (channel != null) {
                channel.disconnect();
            }
        }
    }

    @Override
    public CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException {
        return new CapabilityHint("ssh", id(), manifest().getCapabilityHint());
    }
}
