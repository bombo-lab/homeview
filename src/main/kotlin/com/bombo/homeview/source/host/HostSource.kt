package com.bombo.homeview.source.host

import com.bombo.homeview.source.SnapshotSource
import com.bombo.homeview.source.SourceRead
import com.bombo.homeview.topology.SourceState
import com.bombo.homeview.topology.SourceStatus
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

class HostSource(
    private val file: Path,
    private val staleAfter: Duration,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : SnapshotSource<HostSnapshot> {
    override fun read(): SourceRead<HostSnapshot> {
        if (Files.notExists(file)) return SourceRead.error(MISSING)
        val snapshot =
            try {
                objectMapper.readValue<HostSnapshot>(Files.readString(file))
            } catch (e: JacksonException) {
                return SourceRead.error(UNREADABLE)
            } catch (e: IOException) {
                return SourceRead.error(UNREADABLE)
            }
        return SourceRead.ok(snapshot, stateOf(snapshot.snapshotAt))
    }

    private fun stateOf(snapshotAt: OffsetDateTime): SourceState {
        val age = Duration.between(snapshotAt, OffsetDateTime.now(clock))
        return if (age > staleAfter) {
            SourceState(SourceStatus.STALE, snapshotAt, "호스트 정보가 ${age.toMinutes()}분 전 것입니다")
        } else {
            SourceState(SourceStatus.OK, snapshotAt)
        }
    }

    private companion object {
        const val MISSING = "호스트 파일이 없습니다"
        const val UNREADABLE = "호스트 파일을 해석하지 못했습니다"
    }
}
