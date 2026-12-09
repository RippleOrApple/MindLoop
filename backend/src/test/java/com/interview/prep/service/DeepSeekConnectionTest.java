package com.interview.prep.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DeepSeekConnectionTest {
    /** 通过本地模拟接口核对连通性测试实际发送的模型和回复上限。 */
    @Test void limitsConnectionTestToSixteenTokens() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var request = new AtomicReference<String>();
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] reply = "{\"choices\":[{\"message\":{\"content\":\"OK\"}}]}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            var settings = mock(ModelSettings.class);
            when(settings.preview(url, "示例模型", "", false))
                .thenReturn(new ModelSettings.Connection(url, "示例模型", "fixture", "strict"));
            var mapper = new ObjectMapper();
            new DeepSeekClient(settings, mapper).testConnection(url, "示例模型", "", false);
            var payload = mapper.readTree(request.get());
            assertThat(payload.path("max_tokens").intValue()).isEqualTo(16);
            assertThat(payload.path("model").textValue()).isEqualTo("示例模型");
        } finally {
            server.stop(0);
        }
    }
}
