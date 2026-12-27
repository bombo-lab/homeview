package com.bombo.homeview.source.host

import java.time.OffsetDateTime

/** 수집기가 쓰는 호스트 파일 (SPEC 3.1). */
data class HostSnapshot(
    val snapshotAt: OffsetDateTime,
    val hostname: String,
    val listeners: List<HostListener>,
    val services: List<HostService>,
)

data class HostListener(
    val proto: String,
    val address: String,
    val port: Int,
    val process: String?,
    val pid: Long?,
    val unit: String?,
)

data class HostService(val unit: String, val active: String, val sub: String)
