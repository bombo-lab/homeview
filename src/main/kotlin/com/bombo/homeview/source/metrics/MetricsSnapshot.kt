package com.bombo.homeview.source.metrics

/** [containers]의 키는 컨테이너 이름이다(앞의 슬래시 없음). */
data class MetricsSnapshot(val containers: Map<String, ContainerMetrics>, val host: HostMetrics)

data class ContainerMetrics(val cpuPercent: Double?, val memBytes: Long?, val memLimitBytes: Long?)

data class HostMetrics(
    val cpuPercent: Double?,
    val memTotalBytes: Long?,
    val memAvailableBytes: Long?,
    val diskTotalBytes: Long?,
    val diskAvailableBytes: Long?,
    val uptimeSeconds: Long?,
)
