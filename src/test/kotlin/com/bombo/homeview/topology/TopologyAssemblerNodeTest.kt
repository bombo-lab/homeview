package com.bombo.homeview.topology

import com.bombo.homeview.source.docker.DockerMount
import com.bombo.homeview.source.docker.DockerNetwork
import com.bombo.homeview.source.docker.DockerPort
import com.bombo.homeview.source.host.HostService
import com.bombo.homeview.source.metrics.ContainerMetrics
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll

@DisplayName("TopologyAssembler 노드")
class TopologyAssemblerNodeTest {
    @Nested
    @DisplayName("compose 그룹")
    inner class Compose {
        private val topology =
            assemble(
                docker =
                dockerOk(
                    container("grafana", project = "monitoring"),
                    container("prometheus", project = "monitoring", state = "exited"),
                    container("lonely"),
                ),
            )

        @Test
        @DisplayName("프로젝트 노드를 만들고 실행 수와 전체 수를 넣는다")
        fun projectNode() {
            val project = topology.node("compose:monitoring")

            assertAll(
                { assertThat(project.kind).isEqualTo(NodeKind.COMPOSE_PROJECT) },
                { assertThat(project.attrs["running"]).isEqualTo(1) },
                { assertThat(project.attrs["total"]).isEqualTo(2) },
                { assertThat(project.attrs["configFiles"]).isEqualTo("/srv/monitoring/compose.yml") },
            )
        }

        @Test
        @DisplayName("소속 컨테이너의 parent는 프로젝트이고, 소속이 없으면 null이다")
        fun parent() {
            assertAll(
                { assertThat(topology.node("container:grafana").parent).isEqualTo("compose:monitoring") },
                { assertThat(topology.node("container:lonely").parent).isNull() },
            )
        }
    }

    @Nested
    @DisplayName("컨테이너")
    inner class Containers {
        @Test
        @DisplayName("상태는 대문자, health와 이미지, 포트 목록을 넣는다")
        fun attributes() {
            val published = DockerPort(ip = "100.64.0.10", privatePort = 3000, publicPort = 3000, type = "tcp")
            val exposed = DockerPort(ip = null, privatePort = 9090, publicPort = null, type = "tcp")
            val topology =
                assemble(
                    docker =
                    dockerOk(container("grafana", health = "healthy", ports = listOf(published, exposed))),
                )

            val node = topology.node("container:grafana")

            @Suppress("UNCHECKED_CAST")
            val ports = node.attrs["ports"] as List<Map<String, Any?>>
            assertAll(
                { assertThat(node.status).isEqualTo("RUNNING") },
                { assertThat(node.attrs["health"]).isEqualTo("healthy") },
                { assertThat(node.attrs["image"]).isEqualTo("grafana:1") },
                { assertThat(ports.map { it["exposure"] }).containsExactly(Exposure.TAILNET, Exposure.INTERNAL) },
            )
        }

        @Test
        @DisplayName("Prometheus 값을 이름으로 붙인다")
        fun joinsMetrics() {
            val sample = ContainerMetrics(cpuPercent = 0.4, memBytes = 120L, memLimitBytes = 1024L)
            val topology =
                assemble(docker = dockerOk(container("grafana")), metrics = metricsOk(mapOf("grafana" to sample)))

            assertThat(topology.node("container:grafana").metrics)
                .isEqualTo(NodeMetrics(cpuPercent = 0.4, memBytes = 120L, memLimitBytes = 1024L))
        }

        @Test
        @DisplayName("Prometheus가 실패하면 metrics는 null이다")
        fun metricsNullOnFailure() {
            val topology = assemble(docker = dockerOk(container("grafana")), metrics = failed())

            assertAll(
                { assertThat(topology.node("container:grafana").metrics).isNull() },
                { assertThat(topology.sources.prometheus.status).isEqualTo(SourceStatus.ERROR) },
            )
        }
    }

    @Nested
    @DisplayName("네트워크와 볼륨")
    inner class NetworksAndVolumes {
        private val named =
            DockerMount(
                type = "volume",
                name = "grafana_data",
                source = "/var/lib/docker/volumes/grafana_data/_data",
                destination = "/var/lib/grafana",
                readWrite = true,
            )
        private val bind =
            DockerMount(
                type = "bind",
                name = null,
                source = "/srv/grafana/provisioning",
                destination = "/etc/grafana/provisioning",
                readWrite = false,
            )
        private val tmpfs =
            DockerMount(type = "tmpfs", name = null, source = "", destination = "/tmp", readWrite = true)
        private val topology =
            assemble(
                docker =
                dockerOk(
                    container(
                        "grafana",
                        networks = listOf(attach("monitoring_monitoring"), attach("host")),
                        mounts = listOf(named, bind, tmpfs),
                    ),
                    container("db", networks = listOf(attach("none"))),
                    networks =
                    listOf(
                        DockerNetwork("monitoring_monitoring", "bridge", "10.218.0.0/16"),
                        DockerNetwork("unused", "bridge", "10.230.0.0/16"),
                    ),
                ),
            )

        @Test
        @DisplayName("연결된 네트워크만 표시하고 host와 none은 뺀다")
        fun networks() {
            val ids = topology.nodes.filter { it.kind == NodeKind.NETWORK }.map { it.id }

            assertAll(
                { assertThat(ids).containsExactly("network:monitoring_monitoring") },
                {
                    assertThat(topology.node("network:monitoring_monitoring").attrs)
                        .containsEntry("driver", "bridge")
                        .containsEntry("subnet", "10.218.0.0/16")
                },
            )
        }

        @Test
        @DisplayName("named 볼륨과 bind는 표시하고 tmpfs는 뺀다")
        fun volumes() {
            val ids = topology.nodes.filter { it.kind == NodeKind.VOLUME }.map { it.id }

            assertAll(
                { assertThat(ids).containsExactly("bind:/srv/grafana/provisioning", "volume:grafana_data") },
                { assertThat(topology.node("volume:grafana_data").attrs["type"]).isEqualTo("named") },
                {
                    assertThat(topology.node("bind:/srv/grafana/provisioning").label)
                        .isEqualTo("/srv/grafana/provisioning")
                },
            )
        }
    }

    @Nested
    @DisplayName("호스트")
    inner class Host {
        private val topology =
            assemble(
                host =
                hostOk(
                    listeners =
                    listOf(
                        listener("0.0.0.0", 22, process = "sshd", unit = "ssh.service"),
                        listener("127.0.0.1", 40229),
                    ),
                    services = listOf(HostService(unit = "ssh.service", active = "active", sub = "running")),
                ),
            )

        @Test
        @DisplayName("호스트 노드에 가동 시간, 디스크, CPU, 메모리를 넣는다")
        fun hostNode() {
            val host = topology.node("host:sample-server")

            assertAll(
                {
                    assertThat(host.attrs)
                        .containsEntry("uptimeSeconds", 9_000L)
                        .containsEntry("diskUsedBytes", 40_000L)
                        .containsEntry("diskTotalBytes", 100_000L)
                },
                {
                    assertThat(host.metrics)
                        .isEqualTo(NodeMetrics(cpuPercent = 7.5, memBytes = 6_000L, memLimitBytes = 16_000L))
                },
            )
        }

        @Test
        @DisplayName("서비스 노드와 포트 노드를 만든다")
        fun serviceAndPorts() {
            val ssh = topology.node("port:tcp:0.0.0.0:22")

            assertAll(
                { assertThat(topology.node("service:ssh.service").attrs).containsEntry("sub", "running") },
                { assertThat(ssh.label).isEqualTo(":22") },
                { assertThat(ssh.attrs).containsEntry("exposure", Exposure.PUBLIC).containsEntry("owner", "sshd") },
            )
        }

        @Test
        @DisplayName("소유 프로세스를 모르면 owner는 UNKNOWN이다")
        fun unknownOwner() {
            assertThat(topology.node("port:tcp:127.0.0.1:40229").attrs)
                .containsEntry("owner", "UNKNOWN")
                .containsEntry("exposure", Exposure.LOCALHOST)
        }
    }

    @Nested
    @DisplayName("출처 하나가 실패하면")
    inner class PartialFailure {
        @Test
        @DisplayName("Docker가 실패하면 Docker 노드는 없고 호스트 노드는 남는다")
        fun dockerFailed() {
            val topology = assemble(docker = failed(), host = hostOk(listeners = listOf(listener("0.0.0.0", 22))))
            val dockerKinds =
                arrayOf(NodeKind.CONTAINER, NodeKind.COMPOSE_PROJECT, NodeKind.NETWORK, NodeKind.VOLUME)

            assertAll(
                { assertThat(topology.nodes.map { it.kind }).doesNotContain(*dockerKinds) },
                { assertThat(topology.nodes.map { it.id }).contains("host:sample-server", "port:tcp:0.0.0.0:22") },
                { assertThat(topology.sources.docker.status).isEqualTo(SourceStatus.ERROR) },
            )
        }

        @Test
        @DisplayName("호스트 파일이 실패하면 호스트, 서비스, 포트 노드가 없다")
        fun hostFailed() {
            val topology = assemble(docker = dockerOk(container("grafana")), host = failed())

            assertThat(topology.nodes.map { it.kind }).containsOnly(NodeKind.CONTAINER)
        }
    }

    @Test
    @DisplayName("같은 입력이면 노드 순서가 같다 (id 순서)")
    fun deterministicOrder() {
        val topology = assemble(docker = dockerOk(container("b"), container("a")))

        assertThat(topology.nodes.map { it.id }).containsExactly("container:a", "container:b", "host:sample-server")
    }
}
