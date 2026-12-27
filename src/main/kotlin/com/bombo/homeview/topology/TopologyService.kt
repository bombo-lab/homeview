package com.bombo.homeview.topology

import com.bombo.homeview.source.HomeviewProperties
import com.bombo.homeview.source.SnapshotSource
import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.source.docker.DockerSnapshot
import com.bombo.homeview.source.host.HostSnapshot
import com.bombo.homeview.source.metrics.MetricsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.time.toKotlinDuration

/** 세 출처를 병렬로 읽어 토폴로지를 만든다. 결과는 cacheTtl 동안 재사용한다 (SPEC 6.1). */
@Service
class TopologyService(
    private val dockerSource: SnapshotSource<DockerSnapshot>,
    private val metricsSource: SnapshotSource<MetricsSnapshot>,
    private val hostSource: SnapshotSource<HostSnapshot>,
    private val properties: HomeviewProperties,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: Clock,
) {
    private val mutex = Mutex()
    private var cached: Topology? = null

    suspend fun topology(): Topology = mutex.withLock {
        val now = OffsetDateTime.now(clock)
        val current = cached
        if (current != null && Duration.between(current.generatedAt, now) < properties.cacheTtl) {
            current
        } else {
            assemble(now).also { cached = it }
        }
    }

    private suspend fun assemble(now: OffsetDateTime): Topology = coroutineScope {
        val docker = async { read(dockerSource) }
        val metrics = async { read(metricsSource) }
        val host = async { read(hostSource) }
        TopologyAssembler.assemble(
            generatedAt = now,
            docker = docker.await(),
            metrics = metrics.await(),
            host = host.await(),
        )
    }

    /** 출처 전체 조회에 제한 시간을 건다. 시간이 넘으면 블로킹 호출을 인터럽트한다. */
    private suspend fun <T> read(source: SnapshotSource<T>): SourceRead<T> = try {
        withTimeoutOrNull(properties.sourceTimeout.toKotlinDuration()) {
            runInterruptible(ioDispatcher) { source.read() }
        } ?: SourceRead.error(TIMEOUT)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SourceRead.error(FAILED)
    }

    private companion object {
        const val TIMEOUT = "응답 시간이 초과되었습니다"
        const val FAILED = "출처를 읽지 못했습니다"
    }
}
