package com.bombo.homeview.source.metrics

/** SPEC 3.2의 PromQL. */
enum class PromQuery(val promql: String) {
    CONTAINER_CPU("sum by (name) (rate(container_cpu_usage_seconds_total{name!=\"\"}[1m])) * 100"),
    CONTAINER_MEMORY("container_memory_working_set_bytes{name!=\"\"}"),
    CONTAINER_MEMORY_LIMIT("container_spec_memory_limit_bytes{name!=\"\"}"),
    HOST_CPU("100 - avg(rate(node_cpu_seconds_total{mode=\"idle\"}[1m])) * 100"),
    HOST_MEMORY_TOTAL("node_memory_MemTotal_bytes"),
    HOST_MEMORY_AVAILABLE("node_memory_MemAvailable_bytes"),
    HOST_DISK_SIZE("node_filesystem_size_bytes{mountpoint=\"/\"}"),
    HOST_DISK_AVAILABLE("node_filesystem_avail_bytes{mountpoint=\"/\"}"),
    HOST_UPTIME("time() - node_boot_time_seconds"),
    ;

    val fixtureName: String get() = name.lowercase()
}
