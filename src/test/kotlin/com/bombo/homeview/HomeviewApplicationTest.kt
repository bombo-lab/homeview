package com.bombo.homeview

import com.bombo.homeview.topology.TopologyService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

@SpringBootTest
@DisplayName("HomeviewApplication")
class HomeviewApplicationTest(@Autowired private val topologyService: TopologyService) {
    @Test
    @DisplayName("출처 세 개와 서비스가 연결된 컨텍스트가 뜬다")
    fun contextLoads() {
        assertThat(topologyService).isNotNull()
    }
}
