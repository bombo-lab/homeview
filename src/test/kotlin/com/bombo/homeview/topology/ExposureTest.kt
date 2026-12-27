package com.bombo.homeview.topology

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

@DisplayName("Exposure")
class ExposureTest {
    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource(
        "0.0.0.0, PUBLIC",
        "'::', PUBLIC",
        "*, PUBLIC",
        "100.64.0.10, TAILNET",
        "100.63.255.255, OTHER",
        "100.128.0.1, OTHER",
        "fd7a:115c:a1e0::10, TAILNET",
        "fd7a:115c:a1e1::1, OTHER",
        "127.0.0.1, LOCALHOST",
        "127.0.0.54, LOCALHOST",
        "127.0.0.53%lo, LOCALHOST",
        "'::1', LOCALHOST",
        "192.168.0.10, OTHER",
        "localhost, OTHER",
    )
    @DisplayName("바인딩 주소로 노출 범위를 판정한다")
    fun classifiesBindAddress(address: String, expected: Exposure) {
        assertThat(Exposure.of(address)).isEqualTo(expected)
    }

    @Test
    @DisplayName("호스트 주소가 없으면 INTERNAL이다")
    fun internalWithoutHostAddress() {
        assertThat(Exposure.of(null)).isEqualTo(Exposure.INTERNAL)
        assertThat(Exposure.of("")).isEqualTo(Exposure.INTERNAL)
    }
}
