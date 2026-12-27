package com.bombo.homeview.source.metrics

import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.source.restClient
import com.bombo.homeview.topology.SourceStatus
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Duration
import java.util.concurrent.TimeUnit

@DisplayName("MetricsSource")
class MetricsSourceTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/fixtures/prometheus/$name.json")) { "fixture 없음: $name" }.readText()

    private fun json(body: String): MockResponse =
        MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()

    private fun dispatcher(respond: (PromQuery) -> MockResponse): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val promql = request.url.queryParameter("query")
            val query =
                PromQuery.entries.firstOrNull { it.promql == promql }
                    ?: return MockResponse.Builder().code(400).build()
            return respond(query)
        }
    }

    private fun readWith(
        dispatcher: Dispatcher,
        timeout: Duration = Duration.ofSeconds(3),
    ): SourceRead<MetricsSnapshot> = MockWebServer().use { server ->
        server.dispatcher = dispatcher
        server.start()
        val baseUrl = server.url("/").toString().removeSuffix("/")
        MetricsSource(restClient(baseUrl, timeout), jacksonObjectMapper()).read()
    }

    @Nested
    @DisplayName("Prometheus가 정상 응답하면")
    inner class Ok {
        private val result = readWith(dispatcher { json(fixture(it.fixtureName)) })
        private val snapshot = requireNotNull(result.snapshot)

        @Test
        @DisplayName("OK 상태를 반환한다")
        fun returnsOk() {
            assertThat(result.state.status).isEqualTo(SourceStatus.OK)
        }

        @Test
        @DisplayName("컨테이너 이름별로 CPU, 메모리, 메모리 제한을 묶는다")
        fun containerMetrics() {
            val grafana = requireNotNull(snapshot.containers["grafana"])

            assertAll(
                { assertThat(grafana.cpuPercent).isNotNull().isGreaterThanOrEqualTo(0.0) },
                { assertThat(grafana.memBytes).isNotNull().isPositive() },
                { assertThat(grafana.memLimitBytes).isEqualTo(1_073_741_824L) },
                { assertThat(snapshot.containers.keys).noneMatch { it.startsWith("/") } },
            )
        }

        @Test
        @DisplayName("호스트 CPU, 메모리, 디스크, 가동 시간을 읽는다")
        fun hostMetrics() {
            val host = snapshot.host

            assertAll(
                { assertThat(host.cpuPercent).isNotNull().isBetween(0.0, 100.0) },
                { assertThat(host.memTotalBytes).isNotNull().isGreaterThan(host.memAvailableBytes) },
                { assertThat(host.diskTotalBytes).isNotNull().isGreaterThan(host.diskAvailableBytes) },
                { assertThat(host.uptimeSeconds).isNotNull().isPositive() },
            )
        }
    }

    @Nested
    @DisplayName("값이 숫자가 아니면")
    inner class NotANumber {
        @Test
        @DisplayName("NaN은 null로 바꾼다")
        fun nanBecomesNull() {
            val nan =
                """{"status":"success","data":{"resultType":"vector",""" +
                    """"result":[{"metric":{},"value":[1793964709.4,"NaN"]}]}}"""
            val result =
                readWith(dispatcher { if (it == PromQuery.HOST_CPU) json(nan) else json(fixture(it.fixtureName)) })

            assertThat(result.snapshot?.host?.cpuPercent).isNull()
        }
    }

    @Nested
    @DisplayName("Prometheus가 실패하면")
    inner class Failure {
        @Test
        @DisplayName("500이면 ERROR이다")
        fun serverError() {
            val result = readWith(dispatcher { MockResponse.Builder().code(500).build() })

            assertAll(
                { assertThat(result.state.status).isEqualTo(SourceStatus.ERROR) },
                { assertThat(result.state.message).isEqualTo("Prometheus에 연결하지 못했습니다") },
                { assertThat(result.snapshot).isNull() },
            )
        }

        @Test
        @DisplayName("status가 success가 아니면 ERROR이다")
        fun errorStatus() {
            val result = readWith(dispatcher { json("""{"status":"error","errorType":"bad_data","error":"x"}""") })

            assertThat(result.state.message).isEqualTo("Prometheus 응답을 해석하지 못했습니다")
        }

        @Test
        @DisplayName("제한 시간 안에 응답하지 않으면 ERROR이다")
        fun timeout() {
            val result =
                readWith(
                    dispatcher { MockResponse.Builder().headersDelay(2, TimeUnit.SECONDS).body("{}").build() },
                    timeout = Duration.ofMillis(300),
                )

            assertThat(result.state.message).isEqualTo("Prometheus에 연결하지 못했습니다")
        }
    }
}
