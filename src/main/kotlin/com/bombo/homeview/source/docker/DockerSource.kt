package com.bombo.homeview.source.docker

import com.bombo.homeview.source.SnapshotSource
import com.bombo.homeview.source.SourceRead
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.body
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.time.OffsetDateTime

/** 프록시에서 Docker 정보를 읽는다. GET만 보낸다. */
class DockerSource(private val restClient: RestClient, private val objectMapper: ObjectMapper) :
    SnapshotSource<DockerSnapshot> {
    override fun read(): SourceRead<DockerSnapshot> = try {
        val containers = fetch<List<ContainerSummaryJson>>("/containers/json?all=1")
        val networks = fetch<List<NetworkJson>>("/networks")
        SourceRead.ok(
            DockerSnapshot(
                containers = containers.map { it.toContainer(startedAt(it.id)) },
                networks = networks.map { it.toNetwork() },
            ),
        )
    } catch (e: RestClientException) {
        SourceRead.error(UNREACHABLE)
    } catch (e: JacksonException) {
        SourceRead.error(UNREADABLE)
    }

    /** 한 번도 시작하지 않은 컨테이너는 StartedAt이 0001년이다. */
    private fun startedAt(id: String): OffsetDateTime? =
        fetch<ContainerInspectJson>("/containers/$id/json").state?.startedAt?.takeIf { it.year > 1 }

    private inline fun <reified T> fetch(uri: String): T {
        val body = restClient.get().uri(uri).retrieve().body<String>().orEmpty()
        return objectMapper.readValue<T>(body)
    }

    private companion object {
        const val UNREACHABLE = "Docker 프록시에 연결하지 못했습니다"
        const val UNREADABLE = "Docker 응답을 해석하지 못했습니다"
    }
}
