package com.bombo.homeview.source.metrics

import com.bombo.homeview.source.SnapshotSource
import com.bombo.homeview.source.SourceRead
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.body
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue

/** Prometheus에서 현재 메트릭을 읽는다. GET만 보낸다. */
class MetricsSource(private val restClient: RestClient, private val objectMapper: ObjectMapper) :
    SnapshotSource<MetricsSnapshot> {
    override fun read(): SourceRead<MetricsSnapshot> = try {
        SourceRead.ok(MetricsSnapshot(containers = containerMetrics(), host = hostMetrics()))
    } catch (e: RestClientException) {
        SourceRead.error(UNREACHABLE)
    } catch (e: JacksonException) {
        SourceRead.error(UNREADABLE)
    } catch (e: QueryFailedException) {
        SourceRead.error(UNREADABLE)
    }

    private fun containerMetrics(): Map<String, ContainerMetrics> {
        val cpu = byName(PromQuery.CONTAINER_CPU)
        val memory = byName(PromQuery.CONTAINER_MEMORY)
        val limit = byName(PromQuery.CONTAINER_MEMORY_LIMIT)
        return (cpu.keys + memory.keys + limit.keys).associateWith { name ->
            ContainerMetrics(
                cpuPercent = cpu[name],
                memBytes = memory[name]?.toLong(),
                memLimitBytes = limit[name]?.toLong()?.takeIf { it > 0 },
            )
        }
    }

    private fun hostMetrics(): HostMetrics = HostMetrics(
        cpuPercent = scalar(PromQuery.HOST_CPU),
        memTotalBytes = scalar(PromQuery.HOST_MEMORY_TOTAL)?.toLong(),
        memAvailableBytes = scalar(PromQuery.HOST_MEMORY_AVAILABLE)?.toLong(),
        diskTotalBytes = scalar(PromQuery.HOST_DISK_SIZE)?.toLong(),
        diskAvailableBytes = scalar(PromQuery.HOST_DISK_AVAILABLE)?.toLong(),
        uptimeSeconds = scalar(PromQuery.HOST_UPTIME)?.toLong(),
    )

    private fun byName(query: PromQuery): Map<String, Double> = samples(query)
        .mapNotNull { sample ->
            val name = sample.labels["name"]
            if (name == null) null else name to sample.value
        }.toMap()

    private fun scalar(query: PromQuery): Double? = samples(query).firstOrNull()?.value

    /** NaN과 무한대 값은 버린다(SPEC 6.3). */
    private fun samples(query: PromQuery): List<Sample> {
        val body =
            restClient
                .get()
                .uri("/api/v1/query?query={query}", query.promql)
                .retrieve()
                .body<String>()
                .orEmpty()
        val response = objectMapper.readValue<PromResponseJson>(body)
        if (response.status != SUCCESS) throw QueryFailedException(query)
        return response.data?.result.orEmpty().mapNotNull { result ->
            val value = result.value.getOrNull(1)?.toString()?.toDoubleOrNull()
            if (value == null || !value.isFinite()) null else Sample(result.metric, value)
        }
    }

    private data class Sample(val labels: Map<String, String>, val value: Double)

    private class QueryFailedException(query: PromQuery) : RuntimeException("Prometheus 쿼리 실패: ${query.name}")

    private companion object {
        const val SUCCESS = "success"
        const val UNREACHABLE = "Prometheus에 연결하지 못했습니다"
        const val UNREADABLE = "Prometheus 응답을 해석하지 못했습니다"
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PromResponseJson(val status: String, val data: PromDataJson? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PromDataJson(val result: List<PromResultJson> = emptyList())

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PromResultJson(val metric: Map<String, String> = emptyMap(), val value: List<Any> = emptyList())
