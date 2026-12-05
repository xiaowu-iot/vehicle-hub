package io.github.xiaowuiot.vehicle.integration.support;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboundGuardTest {

    private final OutboundGuard defaults = new OutboundGuard(new IntegrationProperties.Outbound());
    private final OutboundGuard strict = new OutboundGuard(strictProps());

    /** 公有云部署时推荐的收紧配置：内网也不放行。 */
    private static IntegrationProperties.Outbound strictProps() {
        IntegrationProperties.Outbound p = new IntegrationProperties.Outbound();
        p.setAllowPrivate(false);
        return p;
    }

    @ParameterizedTest
    @ValueSource(strings = {"10.0.0.1", "172.16.5.4", "192.168.1.1"})
    void allowsPrivateNetworksByDefaultForOnPremiseDeployments(String address) {
        assertThatCode(() -> defaults.resolve(address)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "::1", "169.254.169.254", "fe80::1", "0.0.0.0", "::ffff:127.0.0.1"})
    void deniesLoopbackAndLinkLocalByDefault(String address) {
        assertThatThrownBy(() -> defaults.resolve(address)).isInstanceOf(BizException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.8.8.8", "::1", "10.0.0.1", "172.16.5.4", "192.168.1.1", "100.64.0.1",
            "169.254.169.254", "fe80::1", "fc00::1", "fd12:3456::1", "0.0.0.0", "::", "224.0.0.1", "255.255.255.255",
            // IPv6 里内嵌 IPv4 的各种写法
            "::ffff:127.0.0.1", "::127.0.0.1", "64:ff9b::a9fe:a9fe", "2002:7f00:1::1"})
    void deniesLoopbackLinkLocalPrivateAndSpecialAddressesWhenStrict(String address) {
        assertThatThrownBy(() -> strict.resolve(address))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getError()).isEqualTo(IntegrationError.OUTBOUND_DENIED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"8.8.8.8", "114.114.114.114", "2001:4860:4860::8888", "[2001:4860:4860::8888]"})
    void allowsPublicAddresses(String address) {
        assertThatCode(() -> defaults.resolve(address)).doesNotThrowAnyException();
    }

    @Test
    void categoriesCanBeOpenedSeparately() throws Exception {
        IntegrationProperties.Outbound p = new IntegrationProperties.Outbound();
        p.setAllowLoopback(true);
        p.setAllowPrivate(false);
        OutboundGuard guard = new OutboundGuard(p);

        assertThat(guard.resolve("127.0.0.1").getHostAddress()).isEqualTo("127.0.0.1");
        assertThatThrownBy(() -> guard.resolve("10.0.0.1")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> guard.resolve("169.254.169.254")).isInstanceOf(BizException.class);
    }

    @Test
    void allowCidrsOpenOnlyTheListedRangeAndDenyCidrsWinOverEverything() throws Exception {
        IntegrationProperties.Outbound p = new IntegrationProperties.Outbound();
        p.setAllowCidrs(List.of("10.1.2.0/24"));
        p.setAllowPrivate(true);
        p.setDenyCidrs(List.of("192.168.100.0/22", "8.8.4.4"));
        OutboundGuard guard = new OutboundGuard(p);

        assertThat(guard.resolve("10.1.2.200")).isNotNull();
        assertThat(guard.resolve("192.168.1.1")).isNotNull();
        assertThatThrownBy(() -> guard.resolve("192.168.103.9")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> guard.resolve("8.8.4.4")).isInstanceOf(BizException.class);
        assertThat(guard.resolve("8.8.8.8")).isNotNull();

        IntegrationProperties.Outbound narrow = new IntegrationProperties.Outbound();
        narrow.setAllowCidrs(List.of("10.1.2.0/24"));
        narrow.setAllowPrivate(false);
        assertThatThrownBy(() -> new OutboundGuard(narrow).resolve("10.1.3.1")).isInstanceOf(BizException.class);
    }

    @Test
    void everyResolvedAddressMustPassNotJustTheFirst() {
        // 攻击者的域名同时解析出一个公网地址和一个内网地址
        OutboundGuard guard = new OutboundGuard(new IntegrationProperties.Outbound(), fakeDns(Map.of(
                "evil.example.com", new String[]{"93.184.216.34", "169.254.169.254"})));

        assertThatThrownBy(() -> guard.resolve("evil.example.com"))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("169.254.169.254");
    }

    @Test
    void trustedPeerIsExempt() throws Exception {
        InetAddress peer = InetAddress.getByName("192.168.1.20");
        assertThat(strict.resolve("192.168.1.20", peer::equals)).isEqualTo(peer);
        assertThatThrownBy(() -> strict.resolve("192.168.1.21", peer::equals)).isInstanceOf(BizException.class);
    }

    @Test
    void validateRejectsDeniedAddressesButToleratesUnresolvableNames() {
        OutboundGuard guard = new OutboundGuard(new IntegrationProperties.Outbound(), fakeDns(Map.of()));

        assertThatThrownBy(() -> guard.validate("127.0.0.1")).isInstanceOf(BizException.class);
        assertThatCode(() -> guard.validate("only-resolvable-in-production.local")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireAllowed("only-resolvable-in-production.local"))
                .isInstanceOf(UncheckedIOException.class);
    }

    @Test
    void kafkaBootstrapServersAreCheckedOneByOne() {
        assertThatCode(() -> defaults.requireAllowedServers("8.8.8.8:9092, SASL_SSL://114.114.114.114:9093"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> defaults.requireAllowedServers("8.8.8.8:9092,PLAINTEXT://127.0.0.1:9092"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> defaults.requireAllowedServers("[::1]:9092")).isInstanceOf(BizException.class);
    }

    @Test
    void asyncResolutionFailsTheFutureInsteadOfThrowing() {
        var future = defaults.resolveAsync("169.254.169.254", 7808);

        assertThatThrownBy(future::join).isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(BizException.class);
        assertThat(OutboundGuard.describe(future.handle((a, e) -> e).join())).contains("169.254.169.254");
        assertThat(defaults.resolveAsync("8.8.8.8", 7808).join().getPort()).isEqualTo(7808);
    }

    @Test
    void cidrRejectsHostNamesAndBadPrefixes() {
        IntegrationProperties.Outbound p = new IntegrationProperties.Outbound();
        p.setAllowCidrs(List.of("intranet.example.com/24"));
        assertThatThrownBy(() -> new OutboundGuard(p)).isInstanceOf(IllegalArgumentException.class);
        p.setAllowCidrs(List.of("10.0.0.0/33"));
        assertThatThrownBy(() -> new OutboundGuard(p)).isInstanceOf(IllegalArgumentException.class);
    }

    private static OutboundGuard.Resolver fakeDns(Map<String, String[]> records) {
        return host -> {
            String[] ips = records.get(host);
            if (ips == null) {
                // 字面量 IP 照常解析，其余当作解析不到
                if (host.matches("[0-9a-fA-F:.]+")) {
                    return InetAddress.getAllByName(host);
                }
                throw new UnknownHostException(host);
            }
            InetAddress[] out = new InetAddress[ips.length];
            for (int i = 0; i < ips.length; i++) {
                out[i] = InetAddress.getByName(ips[i]);
            }
            return out;
        };
    }
}
