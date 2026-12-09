package com.interview.prep.service;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** 为导入和连接测试提供可安全展示的上游失败原因。 */
record ModelFailure(String reason, Recovery recovery) {
    enum Recovery { SKIP_WINDOW, RETRY_WINDOW, RETRY_SERVICE, STOP, RETRY_THEN_STOP }

    /** 暂时性的资料或服务错误仅在本页段重试一次。 */
    boolean retry() {
        return recovery != Recovery.SKIP_WINDOW && recovery != Recovery.STOP;
    }

    /** 鉴权错误或重试后仍无法连接应立即结束余下页段。 */
    boolean stop() {
        return recovery == Recovery.STOP || recovery == Recovery.RETRY_THEN_STOP;
    }

    /** 根据状态码和异常链识别配置、网络与单批资料错误。 */
    static ModelFailure from(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof WebClientResponseException http) {
                int status = http.getStatusCode().value();
                if (status == 400 || status == 429) {
                    String body = http.getResponseBodyAsString().toLowerCase(java.util.Locale.ROOT);
                    if (body.contains("insufficient_quota") || body.contains("insufficient_balance"))
                        return new ModelFailure("模型账户配额或余额不足", Recovery.STOP);
                    if (body.contains("model_not_found") || body.contains("invalid_model"))
                        return new ModelFailure("指定模型不可用，请检查模型名称", Recovery.STOP);
                }
                return switch (status) {
                    case 401, 403 -> new ModelFailure("鉴权失败，请检查密钥和模型权限（HTTP " + status + "）", Recovery.STOP);
                    case 402 -> new ModelFailure("模型账户余额不足（HTTP 402）", Recovery.STOP);
                    case 404 -> new ModelFailure("接口地址或模型不存在（HTTP 404）", Recovery.STOP);
                    case 408, 504 -> new ModelFailure("模型请求超时", Recovery.RETRY_SERVICE);
                    case 429 -> new ModelFailure("模型请求受到限流", Recovery.RETRY_SERVICE);
                    default -> new ModelFailure("模型请求失败（HTTP " + status + "）", status >= 500 ? Recovery.RETRY_SERVICE : Recovery.SKIP_WINDOW);
                };
            }
            if (cause instanceof UnknownHostException || cause instanceof ConnectException || cause instanceof SSLException)
                return new ModelFailure("无法连接模型服务，请检查接口地址和网络", Recovery.RETRY_THEN_STOP);
            if (cause instanceof TimeoutException || cause instanceof java.net.SocketTimeoutException
                || cause instanceof io.netty.handler.timeout.TimeoutException)
                return new ModelFailure("模型请求超时", Recovery.RETRY_SERVICE);
            if (cause instanceof DeepSeekClient.ConfigurationException)
                return new ModelFailure("模型配置不可用，请检查密钥和接口设置", Recovery.STOP);
        }
        if (error instanceof IllegalArgumentException) return new ModelFailure("资料或模型返回格式有误", Recovery.SKIP_WINDOW);
        return new ModelFailure("读取资料或模型响应失败", Recovery.RETRY_WINDOW);
    }
}
