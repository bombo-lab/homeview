package com.bombo.homeview.topology

import com.bombo.homeview.source.HomeviewProperties
import com.bombo.homeview.source.SnapshotSource
import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.source.docker.DockerSnapshot
import com.bombo.homeview.source.host.HostSnapshot
import com.bombo.homeview.source.metrics.MetricsSnapshot
import kotlinx.coroutines.Dispatchers
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.assertj.MockMvcTester
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

@WebMvcTest(TopologyController::class)
@Import(TopologyControllerTest.FakeServiceConfig::class)
@DisplayName("TopologyController")
class TopologyControllerTest(@Autowired private val mvc: MockMvcTester) {
    @TestConfiguration
    class FakeServiceConfig {
        @Bean
        fun topologyService(): TopologyService = TopologyService(
            dockerSource = SnapshotSource<DockerSnapshot> { SourceRead.error("Docker 프록시에 연결하지 못했습니다") },
            metricsSource = SnapshotSource<MetricsSnapshot> { metricsOk() },
            hostSource = SnapshotSource<HostSnapshot> { hostOk() },
            properties =
            HomeviewProperties(
                dockerUrl = "http://unused",
                prometheusUrl = "http://unused",
                hostFile = Path.of("/unused"),
                sourceTimeout = Duration.ofSeconds(3),
                hostStaleAfter = Duration.ofSeconds(90),
                cacheTtl = Duration.ofSeconds(5),
            ),
            ioDispatcher = Dispatchers.IO,
            clock = Clock.fixed(Instant.parse("2026-10-22T01:00:05Z"), ZoneId.of("Asia/Seoul")),
        )
    }

    @Nested
    @DisplayName("GET /api/topology")
    inner class GetTopology {
        @Test
        @DisplayName("생성 시각을 서울 시간대 오프셋으로 반환한다")
        fun returnsGeneratedAtWithSeoulOffset() {
            assertThat(mvc.get().uri("/api/topology"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.generatedAt")
                .isEqualTo("2026-10-22T10:00:05+09:00")
        }

        @Test
        @DisplayName("출처별 상태와 실패 메시지를 반환한다")
        fun returnsSourceStates() {
            val body = assertThat(mvc.get().uri("/api/topology")).hasStatusOk().bodyJson()
            body.extractingPath("$.sources.docker.status").isEqualTo("ERROR")
            body.extractingPath("$.sources.docker.message").isEqualTo("Docker 프록시에 연결하지 못했습니다")
            body.extractingPath("$.sources.prometheus.status").isEqualTo("OK")
            body.extractingPath("$.sources.host.status").isEqualTo("OK")
        }

        @Test
        @DisplayName("노드의 kind를 문자열로 반환한다")
        fun returnsNodes() {
            val body = assertThat(mvc.get().uri("/api/topology")).hasStatusOk().bodyJson()
            body.extractingPath("$.nodes[0].id").isEqualTo("host:sample-server")
            body.extractingPath("$.nodes[0].kind").isEqualTo("HOST")
            body.extractingPath("$.edges").asArray().isEmpty()
        }
    }
}
