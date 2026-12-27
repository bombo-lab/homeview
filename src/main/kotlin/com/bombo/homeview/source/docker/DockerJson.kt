package com.bombo.homeview.source.docker

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.OffsetDateTime

private const val COMPOSE_PROJECT = "com.docker.compose.project"
private const val COMPOSE_CONFIG_FILES = "com.docker.compose.project.config_files"
private const val NO_HEALTHCHECK = "none"

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class ContainerSummaryJson(
    @JsonProperty("Id") val id: String,
    @JsonProperty("Names") val names: List<String> = emptyList(),
    @JsonProperty("Image") val image: String,
    @JsonProperty("State") val state: String,
    @JsonProperty("Labels") val labels: Map<String, String> = emptyMap(),
    @JsonProperty("Ports") val ports: List<PortJson> = emptyList(),
    @JsonProperty("Mounts") val mounts: List<MountJson> = emptyList(),
    @JsonProperty("Health") val health: HealthJson? = null,
    @JsonProperty("NetworkSettings") val networkSettings: NetworkSettingsJson? = null,
) {
    fun toContainer(startedAt: OffsetDateTime?): DockerContainer = DockerContainer(
        name = names.firstOrNull()?.removePrefix("/") ?: id.take(12),
        image = image,
        state = state,
        health = health?.status?.takeUnless { it == NO_HEALTHCHECK },
        startedAt = startedAt,
        composeProject = labels[COMPOSE_PROJECT],
        composeConfigFiles = labels[COMPOSE_CONFIG_FILES],
        ports = ports.map { it.toPort() },
        mounts = mounts.map { it.toMount() },
        networks = networkSettings?.networks.orEmpty().map { (name, endpoint) -> endpoint.toAttachment(name) },
    )
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class PortJson(
    @JsonProperty("IP") val ip: String? = null,
    @JsonProperty("PrivatePort") val privatePort: Int,
    @JsonProperty("PublicPort") val publicPort: Int? = null,
    @JsonProperty("Type") val type: String,
) {
    fun toPort(): DockerPort =
        DockerPort(ip = ip?.ifEmpty { null }, privatePort = privatePort, publicPort = publicPort, type = type)
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class MountJson(
    @JsonProperty("Type") val type: String,
    @JsonProperty("Name") val name: String? = null,
    @JsonProperty("Source") val source: String = "",
    @JsonProperty("Destination") val destination: String,
    @JsonProperty("RW") val rw: Boolean = true,
) {
    fun toMount(): DockerMount =
        DockerMount(type = type, name = name, source = source, destination = destination, readWrite = rw)
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class HealthJson(@JsonProperty("Status") val status: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class NetworkSettingsJson(@JsonProperty("Networks") val networks: Map<String, EndpointJson> = emptyMap())

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class EndpointJson(
    @JsonProperty("IPAddress") val ipAddress: String? = null,
    @JsonProperty("Aliases") val aliases: List<String>? = null,
) {
    fun toAttachment(network: String): DockerAttachment =
        DockerAttachment(network = network, ipAddress = ipAddress?.ifEmpty { null }, aliases = aliases.orEmpty())
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class NetworkJson(
    @JsonProperty("Name") val name: String,
    @JsonProperty("Driver") val driver: String,
    @JsonProperty("IPAM") val ipam: IpamJson? = null,
) {
    fun toNetwork(): DockerNetwork = DockerNetwork(
        name = name,
        driver = driver,
        subnet = ipam?.config.orEmpty().firstNotNullOfOrNull { it.subnet?.ifEmpty { null } },
    )
}

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class IpamJson(@JsonProperty("Config") val config: List<IpamConfigJson>? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class IpamConfigJson(@JsonProperty("Subnet") val subnet: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class ContainerInspectJson(@JsonProperty("State") val state: InspectStateJson? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class InspectStateJson(@JsonProperty("StartedAt") val startedAt: OffsetDateTime? = null)
