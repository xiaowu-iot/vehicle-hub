package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator.Registration;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator.RegistrationResult;
import io.github.xiaowuiot.vehicle.core.device.DeviceDirectory;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.PlatformAuthentication;
import io.github.xiaowuiot.vehicle.platform.setting.SettingService;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * 注册的三种策略、鉴权、终端目录缓存失效。直接调用 core 接口（接入层就是这么用的）。
 */
class DeviceRegistrationIntegrationTest extends IntegrationTestSupport {

    @Autowired
    DeviceAuthenticator authenticator;
    @Autowired
    DeviceDirectory directory;
    @Autowired
    CachedDeviceDirectory cachedDirectory;
    @Autowired
    SettingService settings;
    @Autowired
    DeviceLedgerWriter writer;
    @Autowired
    TerminalRepository terminals;
    @Autowired
    VehicleRepository vehicles;
    @Autowired
    PendingRegistrationRepository pendings;
    @Autowired
    VehicleService vehicleService;
    @Autowired
    TerminalService terminalService;
    @Autowired
    PlatformProperties props;

    @AfterEach
    void restorePolicy() {
        SecurityContextHolder.clearContext();
        settings.update(Map.of("device.registration-policy", ""));
    }

    private static Registration registration(String terminalId, String plate) {
        return new Registration(terminalId, "2019", 44, 100, "MAKER01", "M-100", "DEV" + terminalId.substring(5),
                2, plate, "127.0.0.1:50000");
    }

    private void policy(RegistrationPolicy p) {
        settings.update(Map.of("device.registration-policy", p.name()));
    }

    @Test
    void autoPolicyCreatesTerminalAndVehicle() throws Exception {
        policy(RegistrationPolicy.AUTO);
        String tid = "139" + suffix() + "11";
        String plate = "粤B" + suffix().substring(1);

        RegistrationResult result = authenticator.register(registration(tid, plate));

        assertThat(result.ok()).isTrue();
        assertThat(result.authCode()).hasSize(12);
        // 后台写库前，目录里已经有临时条目，终端紧接着鉴权能通过
        assertThat(authenticator.authenticate(tid, result.authCode(), "860000000000001", "V1.2")).isTrue();
        assertThat(authenticator.authenticate(tid, "WRONGCODE", null, null)).isFalse();

        assertThat(writer.awaitIdle(5000)).isTrue();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            Terminal t = terminals.findByTerminalId(tid).orElseThrow();
            assertThat(t.getAuthCode()).isEqualTo(result.authCode());
            assertThat(t.getProtocolVersion()).isEqualTo("2019");
            assertThat(t.getImei()).isEqualTo("860000000000001");
            assertThat(t.getFirmwareVersion()).isEqualTo("V1.2");
            assertThat(t.isPrimaryTerminal()).isTrue();
            DeviceRef ref = directory.resolve(tid);
            assertThat(ref.plateNo()).isEqualTo(plate);
            assertThat(ref.vehicleId()).isEqualTo(t.getVehicleId());
            assertThat(ref.orgId()).isEqualTo(1L);
        });
        assertThat(vehicles.findByPlateNoAndPlateColor(plate, 2)).isPresent();
        assertThat(directory.findByPlate(plate, 2)).map(DeviceRef::terminalId).contains(tid);

        // 刚注册、还没鉴权成功前重复注册（注册应答丢了）返回原鉴权码；鉴权成功后再注册视为冒充
        String tid2 = "139" + suffix() + "12";
        RegistrationResult first = authenticator.register(registration(tid2, null));
        assertThat(authenticator.register(registration(tid2, null)).authCode()).isEqualTo(first.authCode());
        assertThat(authenticator.authenticate(tid2, first.authCode(), null, null)).isTrue();
        assertThat(authenticator.register(registration(tid2, null)).result())
                .isEqualTo(RegistrationResult.TERMINAL_REGISTERED);
    }

    @Test
    void autoPolicyDoesNotAttachUnknownTerminalToVehicleInUse() throws Exception {
        policy(RegistrationPolicy.AUTO);
        // 第一台终端自动建档，建出车辆并绑定
        String owner = "139" + suffix() + "13";
        String plate = "粤B" + suffix().substring(1);
        authenticator.register(registration(owner, plate));
        assertThat(writer.awaitIdle(5000)).isTrue();
        long vehicleId = await().atMost(Duration.ofSeconds(5))
                .until(() -> terminals.findByTerminalId(owner).map(Terminal::getVehicleId).orElse(null), v -> v != null);

        // 陌生终端报同一个车牌：只建终端，不挂到这辆已经有终端的车上
        String stranger = "139" + suffix() + "14";
        assertThat(authenticator.register(registration(stranger, plate)).ok()).isTrue();
        assertThat(writer.awaitIdle(5000)).isTrue();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            Terminal t = terminals.findByTerminalId(stranger).orElseThrow();
            assertThat(t.getVehicleId()).isNull();
            assertThat(directory.resolve(stranger).vehicleId()).isNull();
        });
        assertThat(terminals.findByVehicleId(vehicleId)).extracting(Terminal::getTerminalId).containsExactly(owner);
        assertThat(directory.findByPlate(plate, 2)).map(DeviceRef::terminalId).contains(owner);

        // 台账里预先建好、还没有终端的车：照常自动绑定
        SecurityContextHolder.getContext().setAuthentication(new PlatformAuthentication(
                new AuthPrincipal(0, "admin", "admin", 1, true, 0), "test", List.of()));
        String reserved = "苏A" + suffix().substring(1);
        long reservedId = vehicleService.create(new VehicleService.VehicleForm(reserved, 2, null, null, null, 1L, null));
        String installed = "139" + suffix() + "15";
        authenticator.register(registration(installed, reserved));
        assertThat(writer.awaitIdle(5000)).isTrue();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            Terminal t = terminals.findByTerminalId(installed).orElseThrow();
            assertThat(t.getVehicleId()).isEqualTo(reservedId);
            assertThat(t.isPrimaryTerminal()).isTrue();
        });
    }

    @Test
    void reviewPolicyQueuesRegistrationUntilApproved() throws Exception {
        policy(RegistrationPolicy.REVIEW);
        String tid = "139" + suffix() + "21";

        assertThat(authenticator.register(registration(tid, null)).result()).isEqualTo(RegistrationResult.NO_TERMINAL);
        assertThat(authenticator.register(registration(tid, null)).result()).isEqualTo(RegistrationResult.NO_TERMINAL);
        assertThat(writer.awaitIdle(5000)).isTrue();
        PendingRegistration p = pendings.findByTerminalId(tid).orElseThrow();
        assertThat(p.getAttempts()).isEqualTo(2);
        assertThat(p.getStatus()).isEqualTo(PendingRegistration.Status.PENDING);
        assertThat(terminals.findByTerminalId(tid)).isEmpty();

        // 管理员审核通过后，终端再注册就成功
        call(HttpMethod.POST, "/api/v1/registrations/" + p.getId() + "/approve", admin(),
                Map.of("orgId", 1), 200);
        RegistrationResult ok = authenticator.register(registration(tid, null));
        assertThat(ok.ok()).isTrue();
        assertThat(authenticator.authenticate(tid, ok.authCode(), null, null)).isTrue();
    }

    /** 待审核的终端不属于任何组织：只管一部分组织的账号看不到别人的终端，也不能审核到自己名下。 */
    @Test
    void pendingRegistrationsAreOnlyForUsersCoveringAllOrgs() throws Exception {
        policy(RegistrationPolicy.REVIEW);
        String tid = "139" + suffix() + "22";
        authenticator.register(registration(tid, "粤D" + suffix().substring(1)));
        assertThat(writer.awaitIdle(5000)).isTrue();
        long id = pendings.findByTerminalId(tid).orElseThrow().getId();

        String s = suffix();
        long org = createdId(call(HttpMethod.POST, "/api/v1/orgs", admin(),
                Map.of("name", "审核范围 " + s, "parentId", 1), 200));
        long role = createdId(call(HttpMethod.POST, "/api/v1/roles", admin(), Map.of("code", "review-" + s,
                "name", "终端管理 " + s, "permissions", List.of("device:view", "device:manage", "org:view")), 200));
        call(HttpMethod.POST, "/api/v1/users", admin(), Map.of("username", "part" + s, "displayName", "分公司",
                "password", "Passw0rd1", "orgId", org, "roleIds", List.of(role)), 200);
        call(HttpMethod.POST, "/api/v1/users", admin(), Map.of("username", "whole" + s, "displayName", "总部",
                "password", "Passw0rd1", "orgId", 1, "roleIds", List.of(role)), 200);

        String part = login("part" + s, "Passw0rd1");
        assertThat(call(HttpMethod.GET, "/api/v1/registrations?keyword=" + tid, part, null, 200)
                .get("data").get("items")).isEmpty();
        String url = "/api/v1/registrations/" + id;
        call(HttpMethod.POST, url + "/approve", part, Map.of("orgId", org), 403);
        call(HttpMethod.POST, url + "/reject", part, null, 403);
        call(HttpMethod.DELETE, url, part, null, 403);
        assertThat(terminals.findByTerminalId(tid)).isEmpty();

        // 不是超级管理员，但管着全部组织：照常能看能审
        assertThat(call(HttpMethod.GET, "/api/v1/registrations?keyword=" + tid, login("whole" + s, "Passw0rd1"), null,
                200).get("data").get("items")).hasSize(1);
    }

    @Test
    void reviewQueueStopsGrowingAtTheCap() throws Exception {
        policy(RegistrationPolicy.REVIEW);
        int before = props.getRegistration().getMaxPending();
        try {
            String known = "139" + suffix() + "41";
            authenticator.register(registration(known, null));
            assertThat(writer.awaitIdle(5000)).isTrue();
            props.getRegistration().setMaxPending((int) pendings.count());

            // 到上限：新终端不再记录，已在列表里的照常更新
            String flood = "139" + suffix() + "42";
            authenticator.register(registration(flood, null));
            authenticator.register(registration(known, null));
            assertThat(writer.awaitIdle(5000)).isTrue();
            assertThat(pendings.findByTerminalId(flood)).isEmpty();
            assertThat(pendings.findByTerminalId(known).orElseThrow().getAttempts()).isEqualTo(2);
        } finally {
            props.getRegistration().setMaxPending(before);
        }
    }

    @Test
    void rejectPolicyRefusesUnknownTerminals() throws Exception {
        policy(RegistrationPolicy.REJECT);
        String tid = "139" + suffix() + "31";

        assertThat(authenticator.register(registration(tid, "粤C" + suffix().substring(1))).result())
                .isEqualTo(RegistrationResult.NO_TERMINAL);
        assertThat(authenticator.authenticate(tid, "ANY", null, null)).isFalse();
        assertThat(writer.awaitIdle(5000)).isTrue();
        assertThat(pendings.findByTerminalId(tid)).isEmpty();
        assertThat(terminals.findByTerminalId(tid)).isEmpty();
        assertThat(directory.resolve(tid).registered()).isFalse();
    }

    @Test
    void directoryCacheIsInvalidatedPreciselyOnLedgerChanges() {
        // 以超级管理员身份直接调服务（测试线程里有模拟请求，没登录会被当成无权限）
        SecurityContextHolder.getContext().setAuthentication(new PlatformAuthentication(
                new AuthPrincipal(0, "admin", "admin", 1, true, 0), "test", List.of()));
        String tid = "139" + suffix() + "41";
        String plate = "苏E" + suffix().substring(1);
        // 先查一次：未建档，负缓存
        assertThat(directory.resolve(tid).registered()).isFalse();

        long vehicleId = vehicleService.create(new VehicleService.VehicleForm(plate, 2, null, null, null, 1L, null));
        long terminalPk = terminalService.create(new TerminalService.TerminalForm(tid, null, null, null, null, null, null,
                null, null, null, null, 1L, null, null, null));
        DeviceRef created = directory.resolve(tid);
        assertThat(created.registered()).isTrue();
        assertThat(created.vehicleId()).isNull();

        terminalService.bind(terminalPk, new TerminalService.BindRequest(vehicleId, null));
        assertThat(directory.resolve(tid).plateNo()).isEqualTo(plate);
        assertThat(directory.findByVehicle(vehicleId)).map(DeviceRef::terminalId).contains(tid);

        // 改车牌：绑定的终端条目、车牌索引都要失效
        String newPlate = "苏F" + suffix().substring(1);
        vehicleService.update(vehicleId, new VehicleService.VehicleForm(newPlate, 2, "LSVAB2BR0MN000001", null, "BUS", 1L, null));
        assertThat(directory.resolve(tid).plateNo()).isEqualTo(newPlate);
        assertThat(directory.resolve(tid).vin()).isEqualTo("LSVAB2BR0MN000001");
        assertThat(directory.findByPlate(plate, 2)).isEmpty();
        assertThat(directory.findByPlate(newPlate, null)).map(DeviceRef::terminalId).contains(tid);
        assertThat(directory.findByVin("LSVAB2BR0MN000001")).map(DeviceRef::terminalId).contains(tid);

        // 解绑：终端条目、车辆索引失效
        terminalService.unbind(terminalPk);
        assertThat(directory.resolve(tid).vehicleId()).isNull();
        assertThat(directory.findByVehicle(vehicleId)).isEmpty();

        // 删除终端：回到未建档
        terminalService.delete(terminalPk);
        assertThat(directory.resolve(tid).registered()).isFalse();
        assertThat(cachedDirectory.hitRate()).isGreaterThan(0);
    }
}
