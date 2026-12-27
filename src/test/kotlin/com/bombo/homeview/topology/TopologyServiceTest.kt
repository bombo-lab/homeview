package com.bombo.homeview.topology

import com.bombo.homeview.source.HomeviewProperties
import com.bombo.homeview.source.SnapshotSource
import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.source.docker.DockerSnapshot
import com.bombo.homeview.source.host.HostSnapshot
import com.bombo.homeview.source.metrics.MetricsSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

@DisplayName("TopologyService")
class TopologyServiceTest {
    private class MutableClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneId.of("Asia/Seoul")

        override fun withZone(zone: ZoneId): Clock = this

        override fun instant(): Instant = now
    }

    private class CountingSource<T>(private val read: () -> SourceRead<T>) : SnapshotSource<T> {
        val calls = AtomicInteger()

        override fun read(): SourceRead<T> {
            calls.incrementAndGet()
            return read.invoke()
        }
    }

    private fun properties(sourceTimeout: Duration = Duration.ofSeconds(3)) = HomeviewProperties(
        dockerUrl = "http://unused",
        prometheusUrl = "http://unused",
        hostFile = Path.of("/unused"),
        sourceTimeout = sourceTimeout,
        hostStaleAfter = Duration.ofSeconds(90),
        cacheTtl = Duration.ofSeconds(5),
    )

    private lateinit var clock: MutableClock
    private lateinit var docker: CountingSource<DockerSnapshot>
    private lateinit var metrics: CountingSource<MetricsSnapshot>
    private lateinit var host: CountingSource<HostSnapshot>

    /** PER_CLASS라서 인스턴스가 테스트 사이에 공유된다. 호출 수와 시계는 테스트마다 새로 만든다. */
    @BeforeEach
    fun setUp() {
        clock = MutableClock(Instant.parse("2026-11-06T10:00:00Z"))
        docker = CountingSource { dockerOk(container("grafana")) }
        metrics = CountingSource { metricsOk() }
        host = CountingSource { hostOk() }
    }

    private fun service(
        dockerSource: SnapshotSource<DockerSnapshot> = docker,
        metricsSource: SnapshotSource<MetricsSnapshot> = metrics,
        hostSource: SnapshotSource<HostSnapshot> = host,
        sourceTimeout: Duration = Duration.ofSeconds(3),
    ) = TopologyService(
        dockerSource = dockerSource,
        metricsSource = metricsSource,
        hostSource = hostSource,
        properties = properties(sourceTimeout),
        ioDispatcher = Dispatchers.IO,
        clock = clock,
    )

    @Nested
    @DisplayName("캐시")
    inner class Cache {
        @Test
        @DisplayName("5초 안의 요청은 출처를 다시 읽지 않고 같은 결과를 준다")
        fun reusesWithinTtl() {
            val service = service()
            val first = runBlocking { service.topology() }

            clock.now = clock.now.plusSeconds(4)
            val second = runBlocking { service.topology() }

            assertAll(
                { assertThat(second).isSameAs(first) },
                { assertThat(docker.calls.get()).isEqualTo(1) },
            )
        }

        @Test
        @DisplayName("5초가 지나면 출처를 다시 읽는다")
        fun refreshesAfterTtl() {
            val service = service()
            runBlocking { service.topology() }

            clock.now = clock.now.plusSeconds(5)
            runBlocking { service.topology() }

            assertThat(docker.calls.get()).isEqualTo(2)
        }
    }

    @Nested
    @DisplayName("출처 실패")
    inner class SourceFailure {
        @Test
        @DisplayName("제한 시간을 넘긴 출처만 ERROR이고 나머지는 정상이다")
        fun timeoutIsolated() {
            val blocked =
                SnapshotSource<DockerSnapshot> {
                    CountDownLatch(1).await()
                    error("도달하지 않음")
                }
            val service = service(dockerSource = blocked, sourceTimeout = Duration.ofMillis(200))

            val topology = runBlocking { service.topology() }

            assertAll(
                { assertThat(topology.sources.docker.status).isEqualTo(SourceStatus.ERROR) },
                { assertThat(topology.sources.docker.message).isEqualTo("응답 시간이 초과되었습니다") },
                { assertThat(topology.sources.host.status).isEqualTo(SourceStatus.OK) },
                { assertThat(topology.nodes.map { it.id }).contains("host:sample-server") },
            )
        }

        @Test
        @DisplayName("출처가 예외를 던지면 그 출처만 ERROR이다")
        fun exceptionIsolated() {
            val broken = SnapshotSource<MetricsSnapshot> { throw IllegalStateException("고장") }

            val topology = runBlocking { service(metricsSource = broken).topology() }

            assertAll(
                { assertThat(topology.sources.prometheus.message).isEqualTo("출처를 읽지 못했습니다") },
                { assertThat(topology.sources.docker.status).isEqualTo(SourceStatus.OK) },
            )
        }
    }
}
