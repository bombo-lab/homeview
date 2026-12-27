package com.bombo.homeview.source.host

import com.bombo.homeview.topology.SourceStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import org.junit.jupiter.api.io.TempDir
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

@DisplayName("HostSource")
class HostSourceTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-06T10:00:00Z"), ZoneId.of("Asia/Seoul"))

    private fun source(dir: Path) = HostSource(
        file = dir.resolve("host.json"),
        staleAfter = Duration.ofSeconds(90),
        objectMapper = jacksonObjectMapper(),
        clock = clock,
    )

    private fun writeHostFile(dir: Path, snapshotAt: String) {
        Files.writeString(
            dir.resolve("host.json"),
            """
            {"snapshotAt":"$snapshotAt","hostname":"sample-server",
             "listeners":[
               {"proto":"tcp","address":"0.0.0.0","port":22,"process":"sshd","pid":1234,"unit":"ssh.service"},
               {"proto":"tcp","address":"127.0.0.1","port":40229,"process":null,"pid":null,"unit":null}],
             "services":[{"unit":"ssh.service","active":"active","sub":"running"}]}
            """.trimIndent(),
        )
    }

    @Nested
    @DisplayName("호스트 파일이 90초 안의 것이면")
    inner class Fresh {
        @Test
        @DisplayName("OK와 스냅샷을 반환한다")
        fun returnsOkWithSnapshot(@TempDir dir: Path) {
            writeHostFile(dir, "2026-11-06T09:59:30+00:00")

            val result = source(dir).read()

            val snapshot = result.snapshot
            assertAll(
                { assertThat(result.state.status).isEqualTo(SourceStatus.OK) },
                { assertThat(result.state.snapshotAt).isAtSameInstantAs(OffsetDateTime.parse("2026-11-06T09:59:30Z")) },
                { assertThat(snapshot?.hostname).isEqualTo("sample-server") },
                { assertThat(snapshot?.listeners).hasSize(2) },
                { assertThat(snapshot?.listeners?.get(1)?.process).isNull() },
                { assertThat(snapshot?.services?.single()?.unit).isEqualTo("ssh.service") },
            )
        }

        @Test
        @DisplayName("routes와 description이 없는 이전 수집기의 파일도 읽는다")
        fun readsFileFromOlderCollector(@TempDir dir: Path) {
            writeHostFile(dir, "2026-11-06T09:59:30+00:00")

            val snapshot = source(dir).read().snapshot

            assertAll(
                { assertThat(snapshot?.routes).isEmpty() },
                { assertThat(snapshot?.services?.single()?.description).isNull() },
            )
        }

        @Test
        @DisplayName("routes와 description을 읽는다")
        fun readsRoutes(@TempDir dir: Path) {
            Files.writeString(
                dir.resolve("host.json"),
                """
                {"snapshotAt":"2026-11-06T09:59:30+00:00","hostname":"sample-server","listeners":[],
                 "services":[{"unit":"ssh.service","active":"active","sub":"running","description":"SSH server"}],
                 "routes":[{"domain":"web.example.com","upstream":"sample-web:8080","proxy":"sample-nginx"}]}
                """.trimIndent(),
            )

            val snapshot = source(dir).read().snapshot

            assertAll(
                { assertThat(snapshot?.services?.single()?.description).isEqualTo("SSH server") },
                {
                    assertThat(snapshot?.routes)
                        .containsExactly(HostRoute("web.example.com", "sample-web:8080", "sample-nginx"))
                },
            )
        }

        @Test
        @DisplayName("정확히 90초 전 것도 OK이다")
        fun boundaryIsOk(@TempDir dir: Path) {
            writeHostFile(dir, "2026-11-06T09:58:30+00:00")

            assertThat(source(dir).read().state.status).isEqualTo(SourceStatus.OK)
        }
    }

    @Nested
    @DisplayName("호스트 파일이 90초보다 오래되었으면")
    inner class Stale {
        @Test
        @DisplayName("STALE과 몇 분 전인지 알리는 메시지를 반환하고 데이터는 유지한다")
        fun returnsStaleWithSnapshot(@TempDir dir: Path) {
            writeHostFile(dir, "2026-11-06T09:58:00+00:00")

            val result = source(dir).read()

            assertAll(
                { assertThat(result.state.status).isEqualTo(SourceStatus.STALE) },
                { assertThat(result.state.message).isEqualTo("호스트 정보가 2분 전 것입니다") },
                { assertThat(result.snapshot).isNotNull() },
            )
        }
    }

    @Nested
    @DisplayName("호스트 파일을 쓸 수 없으면")
    inner class Unusable {
        @Test
        @DisplayName("파일이 없으면 ERROR이다")
        fun missingFile(@TempDir dir: Path) {
            val result = source(dir).read()

            assertAll(
                { assertThat(result.state.status).isEqualTo(SourceStatus.ERROR) },
                { assertThat(result.state.message).isEqualTo("호스트 파일이 없습니다") },
                { assertThat(result.snapshot).isNull() },
            )
        }

        @Test
        @DisplayName("JSON이 깨졌으면 ERROR이다")
        fun brokenJson(@TempDir dir: Path) {
            Files.writeString(dir.resolve("host.json"), "{not json")

            val result = source(dir).read()

            assertThat(result.state.message).isEqualTo("호스트 파일을 해석하지 못했습니다")
        }

        @Test
        @DisplayName("필수 필드가 없으면 ERROR이다")
        fun missingField(@TempDir dir: Path) {
            Files.writeString(dir.resolve("host.json"), """{"snapshotAt":"2026-11-06T09:59:30+00:00"}""")

            val result = source(dir).read()

            assertThat(result.state.message).isEqualTo("호스트 파일을 해석하지 못했습니다")
        }
    }
}
