package com.bombo.homeview.topology

import kotlinx.coroutines.runBlocking
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class TopologyController(private val topologyService: TopologyService) {
    /** MVC 스레드와 코루틴의 경계이다. */
    @GetMapping("/api/topology")
    fun topology(): Topology = runBlocking { topologyService.topology() }
}
