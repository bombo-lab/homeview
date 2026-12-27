package com.bombo.homeview.topology

import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.source.docker.DockerAttachment
import com.bombo.homeview.source.docker.DockerContainer
import com.bombo.homeview.source.docker.DockerMount
import com.bombo.homeview.source.docker.DockerNetwork
import com.bombo.homeview.source.docker.DockerPort
import com.bombo.homeview.source.docker.DockerSnapshot
import com.bombo.homeview.source.host.HostListener
import com.bombo.homeview.source.host.HostRoute
import com.bombo.homeview.source.host.HostService
import com.bombo.homeview.source.host.HostSnapshot
import com.bombo.homeview.source.metrics.ContainerMetrics
import com.bombo.homeview.source.metrics.HostMetrics
import com.bombo.homeview.source.metrics.MetricsSnapshot
import java.time.OffsetDateTime

internal val NOW: OffsetDateTime = OffsetDateTime.parse("2026-11-06T19:00:00+09:00")

internal fun container(
    name: String,
    project: String? = null,
    state: String = "running",
    health: String? = null,
    ports: List<DockerPort> = emptyList(),
    mounts: List<DockerMount> = emptyList(),
    networks: List<DockerAttachment> = emptyList(),
) = DockerContainer(
    name = name,
    image = "$name:1",
    state = state,
    health = health,
    startedAt = NOW.minusDays(1),
    composeProject = project,
    composeConfigFiles = project?.let { "/srv/$it/compose.yml" },
    ports = ports,
    mounts = mounts,
    networks = networks,
)

internal fun attach(network: String) =
    DockerAttachment(network = network, ipAddress = "10.218.0.2", aliases = listOf("alias-$network"))

internal fun dockerOk(
    vararg containers: DockerContainer,
    networks: List<DockerNetwork> = emptyList(),
): SourceRead<DockerSnapshot> = SourceRead.ok(DockerSnapshot(containers.toList(), networks))

internal fun listener(address: String, port: Int, process: String? = null, unit: String? = null) = HostListener(
    proto = "tcp",
    address = address,
    port = port,
    process = process,
    pid = process?.let { 100L },
    unit = unit,
)

internal fun hostOk(
    listeners: List<HostListener> = emptyList(),
    services: List<HostService> = emptyList(),
    routes: List<HostRoute> = emptyList(),
): SourceRead<HostSnapshot> = SourceRead.ok(HostSnapshot(NOW, "sample-server", listeners, services, routes))

internal val HOST_METRICS =
    HostMetrics(
        cpuPercent = 7.5,
        memTotalBytes = 16_000L,
        memAvailableBytes = 10_000L,
        diskTotalBytes = 100_000L,
        diskAvailableBytes = 60_000L,
        uptimeSeconds = 9_000L,
    )

internal fun metricsOk(containers: Map<String, ContainerMetrics> = emptyMap()): SourceRead<MetricsSnapshot> =
    SourceRead.ok(MetricsSnapshot(containers, HOST_METRICS))

internal fun <T> failed(): SourceRead<T> = SourceRead.error("실패")

internal fun assemble(
    docker: SourceRead<DockerSnapshot> = dockerOk(),
    metrics: SourceRead<MetricsSnapshot> = metricsOk(),
    host: SourceRead<HostSnapshot> = hostOk(),
): Topology = TopologyAssembler.assemble(generatedAt = NOW, docker = docker, metrics = metrics, host = host)

internal fun Topology.node(id: String): Node = nodes.single { it.id == id }
