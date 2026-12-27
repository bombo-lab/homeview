package com.bombo.homeview.source.docker

import java.time.OffsetDateTime

data class DockerSnapshot(val containers: List<DockerContainer>, val networks: List<DockerNetwork>)

data class DockerContainer(
    val name: String,
    val image: String,
    val state: String,
    val health: String?,
    val startedAt: OffsetDateTime?,
    val composeProject: String?,
    val composeConfigFiles: String?,
    val ports: List<DockerPort>,
    val mounts: List<DockerMount>,
    val networks: List<DockerAttachment>,
)

/** 게시하지 않은 포트는 [ip]와 [publicPort]가 null이다. */
data class DockerPort(val ip: String?, val privatePort: Int, val publicPort: Int?, val type: String)

data class DockerMount(
    val type: String,
    val name: String?,
    val source: String,
    val destination: String,
    val readWrite: Boolean,
)

data class DockerAttachment(val network: String, val ipAddress: String?, val aliases: List<String>)

data class DockerNetwork(val name: String, val driver: String, val subnet: String?)
