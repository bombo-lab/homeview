package com.bombo.homeview.topology

import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.source.docker.DockerContainer
import com.bombo.homeview.source.docker.DockerMount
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

/** 세 출처의 스냅샷을 토폴로지 하나로 합친다. 순수 함수이다. */
object TopologyAssembler {
    private const val UNKNOWN_OWNER = "UNKNOWN"
    private const val RUNNING = "running"
    private const val VOLUME_MOUNT = "volume"
    private const val BIND_MOUNT = "bind"
    private const val DOCKER_PROXY = "docker-proxy"
    private val hiddenNetworks = setOf("host", "none")

    fun assemble(
        generatedAt: OffsetDateTime,
        docker: SourceRead<DockerSnapshot>,
        metrics: SourceRead<MetricsSnapshot>,
        host: SourceRead<HostSnapshot>,
    ): Topology {
        val hostSnapshot = host.snapshot
        val dockerSnapshot = docker.snapshot
        val nodes =
            buildList<Node> {
                if (hostSnapshot != null) addAll(hostNodes(hostSnapshot, metrics.snapshot?.host))
                if (dockerSnapshot != null) addAll(dockerNodes(dockerSnapshot, metrics.snapshot?.containers))
            }.distinctBy { it.id }.sortedBy { it.id }
        val nodeIds = nodes.mapTo(HashSet()) { it.id }
        return Topology(
            generatedAt = generatedAt,
            sources = Sources(docker = docker.state, prometheus = metrics.state, host = host.state),
            nodes = nodes,
            edges = edges(dockerSnapshot, hostSnapshot, nodeIds),
        )
    }

    private fun hostNodes(snapshot: HostSnapshot, metrics: HostMetrics?): List<Node> =
        listOf(hostNode(snapshot.hostname, metrics)) +
            snapshot.services.map(::serviceNode) +
            snapshot.listeners.map(::portNode) +
            snapshot.routes.map(::domainNode)

    private fun hostNode(hostname: String, metrics: HostMetrics?): Node = Node(
        id = "host:$hostname",
        kind = NodeKind.HOST,
        parent = null,
        label = hostname,
        status = null,
        attrs =
        mapOf(
            "uptimeSeconds" to metrics?.uptimeSeconds,
            "diskUsedBytes" to usedBytes(metrics?.diskTotalBytes, metrics?.diskAvailableBytes),
            "diskTotalBytes" to metrics?.diskTotalBytes,
        ),
        metrics =
        metrics?.let {
            NodeMetrics(
                cpuPercent = it.cpuPercent,
                memBytes = usedBytes(it.memTotalBytes, it.memAvailableBytes),
                memLimitBytes = it.memTotalBytes,
            )
        },
    )

    private fun usedBytes(total: Long?, available: Long?): Long? =
        if (total != null && available != null) total - available else null

    private fun serviceNode(service: HostService): Node = Node(
        id = "service:${service.unit}",
        kind = NodeKind.HOST_SERVICE,
        parent = null,
        label = service.unit,
        status = null,
        attrs = mapOf("active" to service.active, "sub" to service.sub, "description" to service.description),
        metrics = null,
    )

    private fun portNode(listener: HostListener): Node = Node(
        id = portId(listener),
        kind = NodeKind.LISTEN_PORT,
        parent = null,
        label = ":${listener.port}",
        status = null,
        attrs =
        mapOf(
            "proto" to listener.proto,
            "address" to listener.address,
            "port" to listener.port,
            "owner" to (listener.process ?: UNKNOWN_OWNER),
            "pid" to listener.pid,
            "unit" to listener.unit,
            "exposure" to Exposure.of(listener.address),
        ),
        metrics = null,
    )

    private fun domainNode(route: HostRoute): Node = Node(
        id = domainId(route),
        kind = NodeKind.DOMAIN,
        parent = null,
        label = route.domain,
        status = null,
        attrs = mapOf("proxy" to route.proxy, "upstream" to route.upstream),
        metrics = null,
    )

    private fun dockerNodes(snapshot: DockerSnapshot, metrics: Map<String, ContainerMetrics>?): List<Node> =
        projectNodes(snapshot.containers) +
            snapshot.containers.map { containerNode(it, metrics) } +
            networkNodes(snapshot) +
            volumeNodes(snapshot.containers)

    private fun projectNodes(containers: List<DockerContainer>): List<Node> = containers
        .mapNotNull { container -> container.composeProject?.let { it to container } }
        .groupBy({ it.first }, { it.second })
        .map { (project, members) ->
            Node(
                id = "compose:$project",
                kind = NodeKind.COMPOSE_PROJECT,
                parent = null,
                label = project,
                status = null,
                attrs =
                mapOf(
                    "configFiles" to members.firstNotNullOfOrNull { it.composeConfigFiles },
                    "running" to members.count { it.state == RUNNING },
                    "total" to members.size,
                ),
                metrics = null,
            )
        }

    private fun containerNode(container: DockerContainer, metrics: Map<String, ContainerMetrics>?): Node {
        val sample = metrics?.get(container.name)
        return Node(
            id = containerId(container),
            kind = NodeKind.CONTAINER,
            parent = container.composeProject?.let { "compose:$it" },
            label = container.name,
            status = container.state.uppercase(),
            attrs =
            mapOf(
                "image" to container.image,
                "health" to container.health,
                "startedAt" to container.startedAt,
                "ports" to container.ports.map(::portAttrs),
            ),
            metrics =
            sample?.let {
                NodeMetrics(cpuPercent = it.cpuPercent, memBytes = it.memBytes, memLimitBytes = it.memLimitBytes)
            },
        )
    }

    private fun portAttrs(port: DockerPort): Map<String, Any?> = mapOf(
        "containerPort" to port.privatePort,
        "proto" to port.type,
        "hostIp" to port.ip,
        "hostPort" to port.publicPort,
        "exposure" to if (port.publicPort == null) Exposure.INTERNAL else Exposure.of(port.ip),
    )

    private fun networkNodes(snapshot: DockerSnapshot): List<Node> {
        val details = snapshot.networks.associateBy { it.name }
        return snapshot.containers
            .flatMap { container -> container.networks.map { it.network } }
            .distinct()
            .filterNot { it in hiddenNetworks }
            .map { name ->
                val detail = details[name]
                Node(
                    id = "network:$name",
                    kind = NodeKind.NETWORK,
                    parent = null,
                    label = name,
                    status = null,
                    attrs = mapOf("driver" to detail?.driver, "subnet" to detail?.subnet),
                    metrics = null,
                )
            }
    }

    private fun volumeNodes(containers: List<DockerContainer>): List<Node> =
        containers.flatMap { it.mounts }.mapNotNull(::volumeNode).distinctBy { it.id }

    private fun volumeNode(mount: DockerMount): Node? {
        val id = volumeId(mount) ?: return null
        val named = mount.type == VOLUME_MOUNT
        return Node(
            id = id,
            kind = NodeKind.VOLUME,
            parent = null,
            label = if (named) mount.name.orEmpty() else mount.source,
            status = null,
            attrs = mapOf("type" to if (named) "named" else "bind", "source" to mount.source),
            metrics = null,
        )
    }

    /** 두 끝 노드가 모두 있는 엣지만 남긴다 (SPEC 4.4 규칙 4). */
    private fun edges(docker: DockerSnapshot?, host: HostSnapshot?, nodeIds: Set<String>): List<Edge> {
        val dockerEdges = if (docker != null) dockerEdges(docker) else emptyList()
        val portEdges = if (host != null) portEdges(host, docker) else emptyList()
        val routeEdges = if (host != null) routeEdges(host, docker) else emptyList()
        return (dockerEdges + portEdges + routeEdges)
            .filter { it.source in nodeIds && it.target in nodeIds }
            .distinctBy { it.id }
            .sortedBy { it.id }
    }

    private fun dockerEdges(snapshot: DockerSnapshot): List<Edge> = snapshot.containers.flatMap { container ->
        val networkEdges =
            container.networks.map { attachment ->
                edge(
                    kind = EdgeKind.NETWORK_ATTACH,
                    source = containerId(container),
                    target = "network:${attachment.network}",
                    attrs = mapOf("ip" to attachment.ipAddress, "aliases" to attachment.aliases),
                )
            }
        val mountEdges =
            container.mounts.mapNotNull { mount ->
                val target = volumeId(mount) ?: return@mapNotNull null
                edge(
                    kind = EdgeKind.MOUNT,
                    source = containerId(container),
                    target = target,
                    attrs = mapOf("containerPath" to mount.destination, "readOnly" to !mount.readWrite),
                )
            }
        networkEdges + mountEdges
    }

    /** docker-proxy 포트는 컨테이너에, 나머지는 소유 서비스에 잇는다 (SPEC 4.4). */
    private fun portEdges(host: HostSnapshot, docker: DockerSnapshot?): List<Edge> =
        host.listeners.flatMap { listener ->
            val unit = listener.unit
            when {
                listener.process == DOCKER_PROXY -> mappingEdges(listener, docker)

                unit != null ->
                    listOf(edge(EdgeKind.PORT_OWNER, portId(listener), "service:$unit", emptyMap()))

                else -> emptyList()
            }
        }

    private fun mappingEdges(listener: HostListener, docker: DockerSnapshot?): List<Edge> =
        docker?.containers.orEmpty().flatMap { container ->
            container.ports
                .filter { it.publicPort == listener.port && it.type == listener.proto && it.ip == listener.address }
                .map { port ->
                    edge(
                        kind = EdgeKind.PORT_MAPPING,
                        source = portId(listener),
                        target = containerId(container),
                        attrs =
                        mapOf("containerPort" to port.privatePort, "exposure" to Exposure.of(listener.address)),
                    )
                }
        }

    /** upstream의 호스트 부분이 컨테이너 이름이나 네트워크 alias와 같으면 잇는다 (SPEC 4.5). */
    private fun routeEdges(host: HostSnapshot, docker: DockerSnapshot?): List<Edge> = host.routes.flatMap { route ->
        val upstreamHost = route.upstream.substringBeforeLast(':')
        docker?.containers.orEmpty()
            .filter { container ->
                container.name == upstreamHost || container.networks.any { upstreamHost in it.aliases }
            }
            .map { container ->
                edge(
                    kind = EdgeKind.DOMAIN_ROUTE,
                    source = domainId(route),
                    target = containerId(container),
                    attrs = mapOf("upstream" to route.upstream, "proxy" to route.proxy),
                )
            }
    }

    private fun edge(kind: EdgeKind, source: String, target: String, attrs: Map<String, Any?>): Edge =
        Edge(id = "$kind:$source->$target", kind = kind, source = source, target = target, attrs = attrs)

    private fun containerId(container: DockerContainer): String = "container:${container.name}"

    private fun domainId(route: HostRoute): String = "domain:${route.domain}"

    private fun portId(listener: HostListener): String = "port:${listener.proto}:${listener.address}:${listener.port}"

    /** named 볼륨과 bind만 노드가 된다. tmpfs 같은 나머지 마운트는 null이다. */
    private fun volumeId(mount: DockerMount): String? = when (mount.type) {
        VOLUME_MOUNT -> mount.name?.let { "volume:$it" }
        BIND_MOUNT -> "bind:${mount.source}"
        else -> null
    }
}
