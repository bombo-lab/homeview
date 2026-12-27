package com.bombo.homeview.source

import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Duration

/** 연결과 읽기에 같은 제한 시간을 건 RestClient. 출처의 HTTP 요청은 모두 이 클라이언트를 쓴다. */
fun restClient(baseUrl: String, timeout: Duration): RestClient {
    val httpClient =
        HttpClient
            .newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(timeout)
            .build()
    val requestFactory = JdkClientHttpRequestFactory(httpClient).apply { setReadTimeout(timeout) }
    return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build()
}
