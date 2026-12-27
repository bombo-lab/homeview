package com.bombo.homeview.source

import com.bombo.homeview.source.docker.DockerSource
import com.bombo.homeview.source.host.HostSource
import com.bombo.homeview.source.metrics.MetricsSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper
import java.time.Clock

@Configuration
@EnableConfigurationProperties(HomeviewProperties::class)
class SourceConfig(private val properties: HomeviewProperties) {
    @Bean
    fun dockerSource(objectMapper: ObjectMapper): DockerSource =
        DockerSource(restClient(properties.dockerUrl, properties.sourceTimeout), objectMapper)

    @Bean
    fun metricsSource(objectMapper: ObjectMapper): MetricsSource =
        MetricsSource(restClient(properties.prometheusUrl, properties.sourceTimeout), objectMapper)

    @Bean
    fun hostSource(objectMapper: ObjectMapper, clock: Clock): HostSource = HostSource(
        file = properties.hostFile,
        staleAfter = properties.hostStaleAfter,
        objectMapper = objectMapper,
        clock = clock,
    )

    /** Dispatchers.IO는 close()를 지원하지 않는다. Spring이 종료할 때 추론해서 부르지 않게 한다. */
    @Bean(destroyMethod = "")
    fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO
}
