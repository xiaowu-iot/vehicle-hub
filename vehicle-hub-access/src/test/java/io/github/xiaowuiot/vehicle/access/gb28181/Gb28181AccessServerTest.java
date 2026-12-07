package io.github.xiaowuiot.vehicle.access.gb28181;

import io.github.xiaowuiot.protocol.gb28181.manscdp.MansMessage;
import io.github.xiaowuiot.protocol.gb28181.manscdp.Manscdp;
import io.github.xiaowuiot.protocol.gb28181.manscdp.ManscdpXml;
import io.github.xiaowuiot.protocol.gb28181.manscdp.XmlNode;
import io.github.xiaowuiot.protocol.gb28181.server.Credential;
import io.github.xiaowuiot.protocol.gb28181.server.Gb28181Exception;
import io.github.xiaowuiot.protocol.gb28181.sip.DigestAuth;
import io.github.xiaowuiot.protocol.gb28181.sip.SipCodec;
import io.github.xiaowuiot.protocol.gb28181.sip.SipHeaders;
import io.github.xiaowuiot.protocol.gb28181.sip.SipIds;
import io.github.xiaowuiot.protocol.gb28181.sip.SipMessage;
import io.github.xiaowuiot.protocol.gb28181.sip.SipRequest;
import io.github.xiaowuiot.protocol.gb28181.sip.SipResponse;
import io.github.xiaowuiot.protocol.codec.session.SessionManager;
import io.github.xiaowuiot.vehicle.access.AccessProperties;
import io.github.xiaowuiot.vehicle.access.TestSupport.CapturingBus;
import io.github.xiaowuiot.vehicle.access.metrics.AccessMetrics;
import io.github.xiaowuiot.vehicle.access.rawlog.InMemoryRawMessageLog;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.LocalSessionRegistry;
import io.github.xiaowuiot.vehicle.access.support.BlockingTasks;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.gb28181.GbCredentials;
import io.github.xiaowuiot.vehicle.core.gb28181.GbPtz;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class Gb28181AccessServerTest {

    static final String DEVICE = "34020000001320000001";
    static final String CHANNEL = "34020000001310000001";

    final Map<String, GbCredentials.Lookup> ledger = new ConcurrentHashMap<>();
    final CapturingBus bus = new CapturingBus();
    final AccessProperties.Gb28181 config = new AccessProperties.Gb28181();
    InMemoryRawMessageLog rawLog;
    BlockingTasks blocking;
    LocalSessionRegistry registry;
    Gb28181AccessServer server;
    GbAccessSettings settings = new GbAccessSettings("34020000002000000001", "3402000000", "127.0.0.1", 0,
            "default-pass", true, "MD5", 5);

    @BeforeEach
    void start() {
        config.setBindAddress("127.0.0.1");
        rawLog = new InMemoryRawMessageLog(50, 100, 1024, null, Clock.systemUTC());
        blocking = new BlockingTasks("test-gb", 4);
        registry = new LocalSessionRegistry(new SessionManager(), "0");
        server = new Gb28181AccessServer(config, () -> settings,
                id -> ledger.getOrDefault(id, GbCredentials.Lookup.unknown()), new DeviceResolver(DeviceDirectory.NONE),
                rawLog, bus, new AccessMetrics(null), blocking, ZoneId.of("Asia/Shanghai"), Clock.systemUTC(), "0");
        registry.addSource(server);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
        blocking.close();
    }

    @Test
    void credentialPolicy() {
        ledger.put("own", new GbCredentials.Lookup(GbCredentials.Status.ALLOWED, "own-pass"));
        ledger.put("nopass", new GbCredentials.Lookup(GbCredentials.Status.ALLOWED, null));
        ledger.put("off", new GbCredentials.Lookup(GbCredentials.Status.DISABLED, "x"));

        assertThat(server.credential("own").password()).isEqualTo("own-pass");
        assertThat(server.credential("nopass").password()).isEqualTo("default-pass");
        assertThat(server.credential("off").allowed()).isFalse();
        assertThat(server.credential("stranger").password()).isEqualTo("default-pass");

        settings = new GbAccessSettings("34020000002000000001", "3402000000", "127.0.0.1", 0, "", false, "SHA-256", 0);
        Credential stranger = server.credential("stranger");
        assertThat(stranger.allowed()).isFalse();
        assertThat(server.credential("nopass").allowed()).isFalse();
        assertThat(server.credential("own").algorithm()).isEqualTo("SHA-256");
    }

    @Test
    void registerPublishesEventsQueriesCatalogAndJoinsSessionRegistry() throws Exception {
        ledger.put(DEVICE, new GbCredentials.Lookup(GbCredentials.Status.ALLOWED, "secret1"));
        try (Device d = new Device(DEVICE, server.port())) {
            d.register("secret1");

            // 上线：会话登记表里有，事件发出去了
            DeviceSession session = registry.find(DEVICE).orElseThrow();
            assertThat(session.protocol()).isEqualTo(Protocol.GB28181);
            assertThat(registry.all()).extracting(DeviceSession::terminalId).contains(DEVICE);
            waitFor(() -> !bus.of(HubEvent.DeviceConnected.class).isEmpty());
            assertThat(registered()).isNotNull().satisfies(r -> {
                assertThat(r.first()).isTrue();
                assertThat(r.transport()).isEqualTo("UDP");
            });

            // 上线后平台自动查目录：设备回两个通道
            SipRequest query = d.awaitMessage(Manscdp.CATALOG);
            d.ok(query);
            long sn = MansMessage.parse(query.body()).sn();
            d.message(Manscdp.response(Manscdp.CATALOG, sn, DEVICE, XmlNode.text("SumNum", 2),
                    XmlNode.of("DeviceList",
                            XmlNode.of("Item", XmlNode.text("DeviceID", CHANNEL), XmlNode.text("Name", "云台"),
                                    XmlNode.text("Status", "ON"), XmlNode.of("Info", XmlNode.text("PTZType", 1))),
                            XmlNode.of("Item", XmlNode.text("DeviceID", "34020000001310000002"),
                                    XmlNode.text("Status", "OFF")))));
            waitFor(() -> !reports(GbReport.CatalogReceived.class).isEmpty());
            GbReport.CatalogReceived catalog = reports(GbReport.CatalogReceived.class).getFirst();
            assertThat(catalog.channels()).hasSize(2);
            assertThat(catalog.channels().getFirst()).satisfies(c -> {
                assertThat(c.name()).isEqualTo("云台");
                assertThat(c.online()).isTrue();
                assertThat(c.ptzType()).isEqualTo(1);
                assertThat(c.typeCode()).isEqualTo("131");
            });

            // 移动位置
            d.message(Manscdp.notify(Manscdp.MOBILE_POSITION, 9, DEVICE, XmlNode.text("Time", "2026-12-07T10:00:00"),
                    XmlNode.text("Longitude", "116.4"), XmlNode.text("Latitude", "39.9"),
                    XmlNode.text("Speed", "36"), XmlNode.text("Direction", "90")));
            waitFor(() -> !bus.of(HubEvent.LocationReported.class).isEmpty());
            HubEvent.LocationReported loc = bus.of(HubEvent.LocationReported.class).getFirst();
            assertThat(loc.device().terminalId()).isEqualTo(DEVICE);
            assertThat(loc.position().lng()).isEqualTo(116.4);
            assertThat(loc.position().direction()).isEqualTo(90);
            assertThat(loc.position().located()).isTrue();

            // 原始报文：SIP 往来都记下来了
            assertThat(rawLog.recent(DEVICE, 50)).isNotEmpty()
                    .allSatisfy(m -> assertThat(m.protocol()).isEqualTo(Protocol.GB28181));

            // 平台踢下线
            assertThat(registry.disconnect(DEVICE, "test")).isTrue();
            assertThat(registry.find(DEVICE)).isEmpty();
            waitFor(() -> !bus.of(HubEvent.DeviceDisconnected.class).isEmpty());
        }
    }

    @Test
    void signalingFailuresMapToPlatformErrors() {
        assertThat(server.online(DEVICE)).isFalse();
        assertThat(server.ptz(DEVICE, CHANNEL, new GbPtz(GbPtz.Action.LEFT, 100)))
                .failsWithin(1, TimeUnit.SECONDS).withThrowableOfType(java.util.concurrent.ExecutionException.class)
                .havingCause().isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(CommonError.DEVICE_OFFLINE));
        assertThat(Gb28181AccessServer.translate(new Gb28181Exception(Gb28181Exception.Kind.TIMEOUT, "x")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(CommonError.COMMAND_TIMEOUT));
        assertThat(Gb28181AccessServer.translate(new Gb28181Exception(Gb28181Exception.Kind.REJECTED, 486, "x")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(CommonError.COMMAND_REJECTED));
    }

    @Test
    void ptzMapping() {
        assertThat(Gb28181AccessServer.ptzCmd(new GbPtz(GbPtz.Action.STOP, 1)).hex()).isEqualTo("A50F0100000000B5");
        assertThat(Gb28181AccessServer.ptzCmd(new GbPtz(GbPtz.Action.RIGHT, 0x80)).hex())
                .isEqualTo("A50F010180000036");
        assertThat(Gb28181AccessServer.ptzCmd(new GbPtz(GbPtz.Action.UP_LEFT, 0x40)).code()).isEqualTo(0x0A);
        // 变倍速度按比例换成 1~15
        assertThat(Gb28181AccessServer.ptzCmd(new GbPtz(GbPtz.Action.ZOOM_IN, 255)).data3()).isEqualTo(15);
        assertThat(Gb28181AccessServer.ptzCmd(new GbPtz(GbPtz.Action.ZOOM_OUT, 1)).code()).isEqualTo(0x20);
        assertThat(Gb28181AccessServer.ptzCmd(new GbPtz(GbPtz.Action.IRIS_CLOSE, 50)).code()).isEqualTo(0x48);
    }

    @Test
    void statusReportsRestartWhenSipSettingsChange() {
        assertThat(server.status()).hasValueSatisfying(s -> {
            assertThat(s.running()).isTrue();
            assertThat(s.port()).isPositive();
            assertThat(s.restartRequired()).isFalse();
            assertThat(s.defaultPasswordSet()).isTrue();
        });
        settings = new GbAccessSettings("34020000002000000002", "3402000000", "127.0.0.1", 0, "x", true, "MD5", 5);
        assertThat(server.status()).hasValueSatisfying(s -> assertThat(s.restartRequired()).isTrue());
    }

    private GbReport.Registered registered() {
        return reports(GbReport.Registered.class).stream().findFirst().orElse(null);
    }

    private <T extends GbReport> java.util.List<T> reports(Class<T> type) {
        return bus.of(HubEvent.GbDeviceReported.class).stream().map(HubEvent.GbDeviceReported::report)
                .filter(type::isInstance).map(type::cast).toList();
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("等待超时");
            }
            Thread.sleep(20);
        }
    }

    /** 模拟 UDP 国标设备：报文用协议库拼，和线上一样。 */
    static final class Device implements AutoCloseable {
        final String id;
        final DatagramSocket socket;
        final InetSocketAddress server;
        int cseq = 1;

        Device(String id, int port) throws IOException {
            this.id = id;
            this.server = new InetSocketAddress("127.0.0.1", port);
            this.socket = new DatagramSocket(0, server.getAddress());
            socket.setSoTimeout(3000);
        }

        void register(String password) throws IOException {
            send(registerRequest(null));
            SipResponse challenge = (SipResponse) receive();
            assertThat(challenge.status()).isEqualTo(401);
            Map<String, String> c = DigestAuth.parse(challenge.header(SipHeaders.WWW_AUTHENTICATE));
            send(registerRequest(DigestAuth.authorization(null, id, c.get("realm"), password, c.get("nonce"),
                    "REGISTER", "sip:34020000002000000001@3402000000")));
            SipResponse ok = (SipResponse) receive();
            assertThat(ok.status()).isEqualTo(200);
        }

        SipRequest registerRequest(String authorization) {
            SipRequest r = request(SipRequest.REGISTER, "reg-" + id);
            r.addHeader(SipHeaders.CONTACT, "<sip:" + id + "@127.0.0.1:" + socket.getLocalPort() + ">");
            r.addHeader(SipHeaders.EXPIRES, 3600);
            if (authorization != null) {
                r.addHeader(SipHeaders.AUTHORIZATION, authorization);
            }
            return r;
        }

        void message(XmlNode body) throws IOException {
            SipRequest r = request(SipRequest.MESSAGE, SipIds.callId("127.0.0.1"));
            r.body(ManscdpXml.CONTENT_TYPE, ManscdpXml.encode(body));
            send(r);
            // 平台回 200
            SipMessage resp = receive();
            while (resp.isRequest()) {
                ok((SipRequest) resp);
                resp = receive();
            }
        }

        SipRequest request(String method, String callId) {
            SipRequest r = new SipRequest(method, "sip:34020000002000000001@3402000000");
            r.addHeader(SipHeaders.VIA, "SIP/2.0/UDP 127.0.0.1:" + socket.getLocalPort() + ";rport;branch="
                    + SipIds.branch());
            r.addHeader(SipHeaders.FROM, "<sip:" + id + "@3402000000>;tag=" + SipIds.tag());
            r.addHeader(SipHeaders.TO, "<sip:34020000002000000001@3402000000>");
            r.addHeader(SipHeaders.CALL_ID, callId);
            r.addHeader(SipHeaders.CSEQ, (cseq++) + " " + method);
            r.addHeader(SipHeaders.MAX_FORWARDS, 70);
            return r;
        }

        /** 等平台发来某种 MANSCDP 查询（中间的别的请求直接回 200） */
        SipRequest awaitMessage(String cmdType) throws IOException {
            while (true) {
                SipMessage m = receive();
                if (m instanceof SipRequest r && r.hasBody() && MansMessage.parse(r.body()).cmdType().equals(cmdType)) {
                    return r;
                }
                if (m instanceof SipRequest r) {
                    ok(r);
                }
            }
        }

        void ok(SipRequest r) throws IOException {
            send(r.createResponse(200, null, SipIds.tag()));
        }

        void send(SipMessage m) throws IOException {
            byte[] b = m.encode();
            socket.send(new DatagramPacket(b, b.length, server));
        }

        SipMessage receive() throws IOException {
            byte[] buf = new byte[65536];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            socket.receive(p);
            return SipCodec.parse(buf, 0, p.getLength());
        }

        @Override
        public void close() {
            socket.close();
        }
    }
}
