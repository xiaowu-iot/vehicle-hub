package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 一车多终端：任何时候最多一台主终端。
 */
class TerminalBindingIntegrationTest extends IntegrationTestSupport {

    @Test
    void unbindingSecondaryKeepsSinglePrimary() throws Exception {
        String admin = admin();
        String s = suffix();
        long vehicle = createdId(call(HttpMethod.POST, "/api/v1/vehicles", admin,
                Map.of("plateNo", "晋A" + s.substring(1), "plateColor", 2, "orgId", 1), 200));
        long a = terminal(admin, "139" + s + "01");
        long b = terminal(admin, "139" + s + "02");
        long c = terminal(admin, "139" + s + "03");
        for (long t : new long[]{a, b, c}) {
            call(HttpMethod.POST, "/api/v1/terminals/" + t + "/bind", admin, Map.of("vehicleId", vehicle), 200);
        }
        assertThat(primary(admin, a)).isTrue();

        // 解绑副终端：主终端不变，也不能把另一台副终端提成第二台主终端
        call(HttpMethod.POST, "/api/v1/terminals/" + b + "/unbind", admin, null, 200);
        assertThat(primary(admin, a)).isTrue();
        assertThat(primary(admin, c)).isFalse();

        // 解绑主终端：剩下的那台接任
        call(HttpMethod.POST, "/api/v1/terminals/" + a + "/unbind", admin, null, 200);
        assertThat(primary(admin, c)).isTrue();
    }

    private long terminal(String admin, String terminalId) throws Exception {
        return createdId(call(HttpMethod.POST, "/api/v1/terminals", admin, Map.of("terminalId", terminalId, "orgId", 1),
                200));
    }

    private boolean primary(String admin, long id) throws Exception {
        return call(HttpMethod.GET, "/api/v1/terminals/" + id, admin, null, 200).at("/data/primaryTerminal").asBoolean();
    }
}
