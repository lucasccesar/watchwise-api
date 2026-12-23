package com.watchwise.watchwise_api.common.http;

import lombok.RequiredArgsConstructor;
import org.springframework.core.MethodParameter;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;

@RestControllerAdvice
@RequiredArgsConstructor
public class PrivateReadCacheAdvice implements ResponseBodyAdvice<Object> {
    private final ObjectMapper mapper;

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return returnType.hasMethodAnnotation(PrivateReadCache.class);
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
            Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request, ServerHttpResponse response) {
        if (body == null || !(request instanceof ServletServerHttpRequest servletRequest)
                || !(response instanceof ServletServerHttpResponse servletResponse)
                || servletResponse.getServletResponse().getStatus() != HttpStatus.OK.value()) {
            return body;
        }
        int seconds = returnType.getMethodAnnotation(PrivateReadCache.class).maxAgeSeconds();
        CacheControl control = seconds == 0 ? CacheControl.noCache() : CacheControl.maxAge(Duration.ofSeconds(seconds));
        var nativeResponse = servletResponse.getServletResponse();
        nativeResponse.setHeader(HttpHeaders.CACHE_CONTROL, control.cachePrivate().getHeaderValue());
        nativeResponse.addHeader(HttpHeaders.VARY, HttpHeaders.COOKIE);
        Object fingerprint = body instanceof CacheFingerprint value ? value.cacheFingerprint() : body;
        String etag = "W/\"" + digest(mapper.writeValueAsBytes(fingerprint)) + "\"";
        ServletWebRequest conditional = new ServletWebRequest(servletRequest.getServletRequest(), nativeResponse);
        boolean unchanged = conditional.checkNotModified(etag);
        nativeResponse.setHeader(HttpHeaders.ETAG, etag);
        return unchanged ? null : body;
    }

    private String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
