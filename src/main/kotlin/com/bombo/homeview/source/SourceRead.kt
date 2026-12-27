package com.bombo.homeview.source

import com.bombo.homeview.topology.SourceState
import com.bombo.homeview.topology.SourceStatus

/** 출처 하나의 조회 결과. 실패해도 예외 대신 ERROR 상태를 담아 반환한다. */
data class SourceRead<out T>(val snapshot: T?, val state: SourceState) {
    companion object {
        fun <T> ok(snapshot: T, state: SourceState = SourceState(SourceStatus.OK)): SourceRead<T> =
            SourceRead(snapshot, state)

        fun <T> error(message: String): SourceRead<T> =
            SourceRead(null, SourceState(SourceStatus.ERROR, message = message))
    }
}

fun interface SnapshotSource<T> {
    fun read(): SourceRead<T>
}
