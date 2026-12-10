package io.github.xiaowuiot.vehicle.core.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PublicHostCheckTest {

    @Test
    void loopbackOrBlankHostIsLocalOnly() {
        assertThat(PublicHostCheck.isLocalOnly("127.0.0.1")).isTrue();
        assertThat(PublicHostCheck.isLocalOnly(" LocalHost ")).isTrue();
        assertThat(PublicHostCheck.isLocalOnly("")).isTrue();
        assertThat(PublicHostCheck.isLocalOnly(null)).isTrue();
        assertThat(PublicHostCheck.isLocalOnly("192.168.6.124")).isFalse();
        assertThat(PublicHostCheck.isLocalOnly("vehicle.example.com")).isFalse();
    }

    @Test
    void warnsOnlyWhenTerminalsGetTheAddress() {
        HubProperties props = new HubProperties();
        assertThat(PublicHostCheck.needsWarning(props)).isTrue();

        props.setRoles(List.of(HubRole.PLATFORM, HubRole.INTEGRATION));
        assertThat(PublicHostCheck.needsWarning(props)).isFalse();

        props.setRoles(List.of(HubRole.MEDIA));
        assertThat(PublicHostCheck.needsWarning(props)).isTrue();
        props.setPublicHost("192.168.6.124");
        assertThat(PublicHostCheck.needsWarning(props)).isFalse();
    }
}
