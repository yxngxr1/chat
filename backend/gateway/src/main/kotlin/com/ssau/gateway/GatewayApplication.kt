package com.ssau.gateway

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.runApplication
import org.springframework.cloud.gateway.config.HttpClientCustomizer
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter
import org.springframework.cloud.gateway.route.RouteLocator
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder
import org.springframework.context.annotation.Bean
import org.springframework.core.annotation.Order
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod

fun main(args: Array<String>) {
    runApplication<GatewayApplication>(*args)
}

@ConfigurationProperties("gateway")
data class Targets(val chatUri: String, val eventsUri: String, val eventsOrigin: String)

@SpringBootApplication(proxyBeanMethods = false)
@EnableConfigurationProperties(Targets::class)
class GatewayApplication {
    @Bean
    fun routes(builder: RouteLocatorBuilder, targets: Targets): RouteLocator {
        val routes = builder.routes()
        routes.route("chat-http") { route ->
            // WebsocketRoutingFilter would otherwise upgrade even an http:// route.
            route.path("/api/**", "/v3/api-docs/**").and()
                .predicate { !it.request.headers.isWebSocketUpgrade() }
                .uri(targets.chatUri)
        }
        if (targets.eventsUri.isNotBlank()) {
            routes.route("events") { route ->
                route.predicate { exchange ->
                    val request = exchange.request
                    val headers = request.headers
                    request.method == HttpMethod.GET &&
                        request.uri.rawPath == "/ws/events" && request.uri.rawQuery == null &&
                        headers.isWebSocketUpgrade() &&
                        headers["X-Forwarded-Proto"] == listOf("wss") &&
                        (!headers.containsHeader(HttpHeaders.ORIGIN) || headers[HttpHeaders.ORIGIN] == listOf(targets.eventsOrigin))
                }.filters { filters ->
                    // Without Origin the downstream WS client would invent the internal service origin.
                    filters.setRequestHeader(HttpHeaders.ORIGIN, targets.eventsOrigin)
                }.uri(targets.eventsUri)
            }
        }
        return routes.build()
    }

    @Bean
    fun noTransportRetries() = HttpClientCustomizer { client -> client.disableRetry(true) }

    // SCG removes Forwarded and X-Forwarded-* at order 0. Only restore the public
    // authority and scheme. The local ClusterIP is behind Traefik, which replaces
    // untrusted X-Forwarded-Proto and preserves Host on each entry point.
    @Bean
    @Order(1)
    fun externalAddress() = HttpHeadersFilter { input, exchange ->
        val request = exchange.request
        val proto = request.headers["X-Forwarded-Proto"]?.singleOrNull()
        HttpHeaders().apply {
            addAll(input)
            set("X-Forwarded-Host", request.uri.rawAuthority)
            if (proto == "http" || proto == "https" || proto == "wss") {
                set("X-Forwarded-Proto", proto)
                val port = request.uri.port.takeIf { it > 0 } ?: if (proto == "http") 80 else 443
                set("X-Forwarded-Port", port.toString())
            }
        }
    }
}

private fun HttpHeaders.isWebSocketUpgrade() =
    get(HttpHeaders.UPGRADE).orEmpty().any { value ->
        value.split(',').any { it.trim().equals("websocket", ignoreCase = true) }
    }
