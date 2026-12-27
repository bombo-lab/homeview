package com.bombo.homeview.topology

import com.bombo.homeview.source.docker.DockerMount
import com.bombo.homeview.source.docker.DockerPort
import com.bombo.homeview.source.host.HostRoute
import com.bombo.homeview.source.host.HostService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertAll

@DisplayName("TopologyAssembler 엣지")
class TopologyAssemblerEdgeTest {
    private fun Topology.edge(id: String): Edge = edges.single { it.id == id }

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
            source = "/srv/provisioning",
            destination = "/etc/grafana/provisioning",
            readWrite = false,
        )

    private val grafana =
        container(
            "grafana",
            project = "monitoring",
            networks = listOf(attach("monitoring_monitoring"), attach("host")),
            mounts = listOf(named, bind),
            ports = listOf(DockerPort(ip = "100.64.0.10", privatePort = 3000, publicPort = 3000, type = "tcp")),
        )

    private val sshService = HostService(unit = "ssh.service", active = "active", sub = "running")

    private val dockerService = HostService(unit = "docker.service", active = "active", sub = "running")

    private val proxyListener = listener("100.64.0.10", 3000, process = "docker-proxy", unit = "docker.service")

    private val sshListener = listener("0.0.0.0", 22, process = "sshd", unit = "ssh.service")

    @Nested
    @DisplayName("Docker 관계")
    inner class DockerRelations {
        private val topology = assemble(docker = dockerOk(grafana))

        @Test
        @DisplayName("네트워크 연결 엣지에 IP와 alias를 넣고, 숨긴 네트워크로는 엣지를 만들지 않는다")
        fun networkAttach() {
            val edge = topology.edge("NETWORK_ATTACH:container:grafana->network:monitoring_monitoring")

            assertAll(
                {
                    assertThat(edge.attrs)
                        .containsEntry("ip", "10.218.0.2")
                        .containsEntry("aliases", listOf("alias-monitoring_monitoring"))
                },
                { assertThat(topology.edges.map { it.target }).doesNotContain("network:host") },
            )
        }

        @Test
        @DisplayName("마운트 엣지에 컨테이너 경로와 읽기 전용 여부를 넣는다")
        fun mount() {
            val volumeEdge = "MOUNT:container:grafana->volume:grafana_data"
            val bindEdge = "MOUNT:container:grafana->bind:/srv/provisioning"

            assertAll(
                {
                    assertThat(topology.edge(volumeEdge).attrs)
                        .containsEntry("containerPath", "/var/lib/grafana")
                        .containsEntry("readOnly", false)
                },
                { assertThat(topology.edge(bindEdge).attrs).containsEntry("readOnly", true) },
            )
        }
    }

    @Nested
    @DisplayName("포트 연결 (SPEC 4.4)")
    inner class Ports {
        private val topology =
            assemble(
                docker = dockerOk(grafana),
                host =
                hostOk(
                    listeners =
                    listOf(
                        proxyListener,
                        sshListener,
                        listener("127.0.0.1", 631, process = "cupsd", unit = "cups.service"),
                        listener("127.0.0.1", 40229),
                    ),
                    services = listOf(sshService, dockerService),
                ),
            )

        @Test
        @DisplayName("docker-proxy 포트는 같은 주소와 포트의 컨테이너에 PORT_MAPPING으로 잇는다")
        fun portMapping() {
            val edge = topology.edge("PORT_MAPPING:port:tcp:100.64.0.10:3000->container:grafana")

            assertThat(edge.attrs).containsEntry("containerPort", 3000).containsEntry("exposure", Exposure.TAILNET)
        }

        @Test
        @DisplayName("docker-proxy 포트는 docker.service에 PORT_OWNER로 잇지 않는다")
        fun noOwnerForDockerProxy() {
            assertThat(topology.edges.map { it.id })
                .doesNotContain("PORT_OWNER:port:tcp:100.64.0.10:3000->service:docker.service")
        }

        @Test
        @DisplayName("유닛이 있는 포트는 서비스에 PORT_OWNER로 잇는다")
        fun portOwner() {
            assertThat(topology.edge("PORT_OWNER:port:tcp:0.0.0.0:22->service:ssh.service").kind)
                .isEqualTo(EdgeKind.PORT_OWNER)
        }

        @Test
        @DisplayName("서비스 노드가 없으면 엣지를 만들지 않는다")
        fun noDanglingOwner() {
            assertThat(topology.edges.map { it.target }).doesNotContain("service:cups.service")
        }

        @Test
        @DisplayName("소유자를 모르는 포트에는 엣지가 없다")
        fun unknownOwnerHasNoEdge() {
            assertThat(topology.edges.map { it.source }).doesNotContain("port:tcp:127.0.0.1:40229")
        }

        @Test
        @DisplayName("주소가 다르면 연결하지 않는다")
        fun differentAddress() {
            val loopback = listener("127.0.0.1", 3000, process = "docker-proxy", unit = "docker.service")
            val other = assemble(docker = dockerOk(grafana), host = hostOk(listeners = listOf(loopback)))

            assertThat(other.edges.filter { it.kind == EdgeKind.PORT_MAPPING }).isEmpty()
        }
    }

    @Nested
    @DisplayName("도메인 경로 (SPEC 4.5)")
    inner class DomainRoutes {
        private val web = container("sample-web", networks = listOf(attach("sample_public")))

        private fun route(upstream: String) =
            HostRoute(domain = "web.example.com", upstream = upstream, proxy = "sample-nginx")

        @Test
        @DisplayName("upstream이 컨테이너 이름이면 DOMAIN_ROUTE로 잇는다")
        fun byContainerName() {
            val topology = assemble(docker = dockerOk(web), host = hostOk(routes = listOf(route("sample-web:8080"))))

            assertThat(topology.edge("DOMAIN_ROUTE:domain:web.example.com->container:sample-web").attrs)
                .containsEntry("upstream", "sample-web:8080")
                .containsEntry("proxy", "sample-nginx")
        }

        @Test
        @DisplayName("upstream이 네트워크 alias여도 DOMAIN_ROUTE로 잇는다")
        fun byAlias() {
            val host = hostOk(routes = listOf(route("alias-sample_public:8080")))

            assertThat(assemble(docker = dockerOk(web), host = host).edges.map { it.id })
                .contains("DOMAIN_ROUTE:domain:web.example.com->container:sample-web")
        }

        @Test
        @DisplayName("대상 컨테이너가 없으면 도메인 노드만 남는다")
        fun missingTarget() {
            val topology = assemble(docker = dockerOk(web), host = hostOk(routes = listOf(route("gone:8080"))))

            assertAll(
                { assertThat(topology.node("domain:web.example.com").attrs).containsEntry("upstream", "gone:8080") },
                { assertThat(topology.edges.filter { it.kind == EdgeKind.DOMAIN_ROUTE }).isEmpty() },
            )
        }
    }

    @Nested
    @DisplayName("출처 하나가 실패하면")
    inner class PartialFailure {
        @Test
        @DisplayName("Docker가 실패하면 PORT_MAPPING은 없고 PORT_OWNER는 남는다")
        fun dockerFailed() {
            val host = hostOk(listeners = listOf(proxyListener, sshListener), services = listOf(sshService))

            val topology = assemble(docker = failed(), host = host)

            assertThat(topology.edges.map { it.kind }).containsExactly(EdgeKind.PORT_OWNER)
        }

        @Test
        @DisplayName("호스트 파일이 실패하면 포트 엣지는 없고 Docker 엣지는 남는다")
        fun hostFailed() {
            val topology = assemble(docker = dockerOk(grafana), host = failed())

            assertThat(topology.edges.map { it.kind }.toSet())
                .containsExactlyInAnyOrder(EdgeKind.NETWORK_ATTACH, EdgeKind.MOUNT)
        }
    }

    @Test
    @DisplayName("엣지는 id 순서로 정렬된다")
    fun sortedById() {
        val topology = assemble(docker = dockerOk(grafana))

        assertThat(topology.edges.map { it.id }).isNotEmpty().isSorted()
    }
}
