package com.bombo.homeview.source.docker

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

@DisplayName("DockerSource")
class DockerSourceTest {
    private fun fixture(path: String): String =
        requireNotNull(javaClass.getResource("/fixtures/$path")) { "fixture 없음: $path" }.readText()

    private fun json(body: String): MockResponse =
        MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build()

    private val fixtures =
        object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path == "/containers/json" -> json(fixture("docker/containers.json"))
                    path == "/networks" -> json(fixture("docker/networks.json"))
                    path.startsWith("/containers/") && path.endsWith("/json") -> json(fixture("docker/inspect.json"))
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }

    private fun readWith(
        dispatcher: Dispatcher,
        timeout: Duration = Duration.ofSeconds(3),
    ): Pair<SourceRead<DockerSnapshot>, Int> = MockWebServer().use { server ->
        server.dispatcher = dispatcher
        server.start()
        val baseUrl = server.url("/").toString().removeSuffix("/")
        val source = DockerSource(restClient(baseUrl, timeout), jacksonObjectMapper())
        source.read() to server.requestCount
    }

    @Nested
    @DisplayName("프록시가 정상 응답하면")
    inner class Ok {
        private val result = readWith(fixtures)
        private val snapshot = requireNotNull(result.first.snapshot)

        @Test
        @DisplayName("OK 상태를 반환한다")
        fun returnsOk() {
            assertThat(result.first.state.status).isEqualTo(SourceStatus.OK)
        }

        @Test
        @DisplayName("이름 앞의 슬래시를 뗀다")
        fun stripsLeadingSlash() {
            assertThat(snapshot.containers.map { it.name })
                .contains("grafana", "prometheus", "homeview-app")
                .noneMatch { it.startsWith("/") }
        }

        @Test
        @DisplayName("compose 라벨, 포트, 마운트, 네트워크를 읽는다")
        fun readsContainerDetails() {
            val grafana = snapshot.containers.single { it.name == "grafana" }
            val port = DockerPort(ip = "100.64.0.10", privatePort = 3000, publicPort = 3000, type = "tcp")

            assertAll(
                { assertThat(grafana.composeProject).isEqualTo("monitoring") },
                { assertThat(grafana.composeConfigFiles).endsWith("docker-compose.yml") },
                { assertThat(grafana.state).isEqualTo("running") },
                { assertThat(grafana.ports).contains(port) },
                {
                    assertThat(grafana.mounts).anySatisfy { mount ->
                        assertThat(mount.type).isEqualTo("volume")
                        assertThat(mount.name).isEqualTo("monitoring_grafana_data")
                        assertThat(mount.destination).isEqualTo("/var/lib/grafana")
                        assertThat(mount.readWrite).isTrue()
                    }
                },
                { assertThat(grafana.networks.map { it.network }).containsExactly("monitoring_monitoring") },
                { assertThat(grafana.networks.single().ipAddress).isNotBlank() },
            )
        }

        @Test
        @DisplayName("healthcheck가 없으면 health는 null이고, 있으면 그 값이다")
        fun mapsHealth() {
            assertAll(
                { assertThat(snapshot.containers.single { it.name == "grafana" }.health).isNull() },
                { assertThat(snapshot.containers.single { it.name == "homeview-app" }.health).isEqualTo("healthy") },
            )
        }

        @Test
        @DisplayName("게시하지 않은 포트는 호스트 주소와 호스트 포트가 null이다")
        fun unpublishedPort() {
            val prometheus = snapshot.containers.single { it.name == "prometheus" }

            assertThat(prometheus.ports)
                .contains(DockerPort(ip = null, privatePort = 9090, publicPort = null, type = "tcp"))
        }

        @Test
        @DisplayName("inspect 응답에서 시작 시각을 읽는다")
        fun readsStartedAt() {
            assertThat(snapshot.containers).allSatisfy { assertThat(it.startedAt).isNotNull() }
        }

        @Test
        @DisplayName("네트워크 드라이버와 서브넷을 읽는다")
        fun readsNetworks() {
            val monitoring = snapshot.networks.single { it.name == "monitoring_monitoring" }

            assertAll(
                { assertThat(monitoring.driver).isEqualTo("bridge") },
                { assertThat(monitoring.subnet).isNotBlank() },
                { assertThat(snapshot.networks.map { it.name }).contains("host", "none") },
            )
        }

        @Test
        @DisplayName("목록, 네트워크, 컨테이너별 inspect만 요청한다")
        fun requestCount() {
            assertThat(result.second).isEqualTo(2 + snapshot.containers.size)
        }
    }

    @Nested
    @DisplayName("프록시가 실패하면")
    inner class Failure {
        @Test
        @DisplayName("500이면 ERROR이다")
        fun serverError() {
            val dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse.Builder().code(500).build()
                }

            val result = readWith(dispatcher).first

            assertAll(
                { assertThat(result.state.status).isEqualTo(SourceStatus.ERROR) },
                { assertThat(result.state.message).isEqualTo("Docker 프록시에 연결하지 못했습니다") },
                { assertThat(result.snapshot).isNull() },
            )
        }

        @Test
        @DisplayName("제한 시간 안에 응답하지 않으면 ERROR이다")
        fun timeout() {
            val dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        MockResponse.Builder().headersDelay(2, TimeUnit.SECONDS).body("[]").build()
                }

            val result = readWith(dispatcher, timeout = Duration.ofMillis(300)).first

            assertThat(result.state.message).isEqualTo("Docker 프록시에 연결하지 못했습니다")
        }

        @Test
        @DisplayName("응답을 해석하지 못하면 ERROR이다")
        fun unreadable() {
            val dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse = json("{not json")
                }

            val result = readWith(dispatcher).first

            assertThat(result.state.message).isEqualTo("Docker 응답을 해석하지 못했습니다")
        }
    }
}
