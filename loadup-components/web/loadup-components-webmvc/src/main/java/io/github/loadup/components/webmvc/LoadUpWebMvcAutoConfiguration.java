/*
 * Copyright (C) 2025-2026 LoadUp Cloud
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.loadup.components.webmvc;

import io.github.loadup.components.observability.ApiResultMetrics;
import io.github.loadup.components.runtime.autoconfigure.InternalApiAutoConfiguration;
import io.github.loadup.components.runtime.internalapi.InternalApiPathMatcher;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@AutoConfiguration(
        beforeName = "org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration",
        after = InternalApiAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
/** Auto-configures LoadUp MVC response handling and request limits. */
public class LoadUpWebMvcAutoConfiguration {
    @Bean
    public WebMvcConfigurer loadUpProtocolResponseRouting(ApiPathMatcher paths) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new ProtocolResponseInterceptor(paths));
            }
        };
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "loadup.webmvc.request-body", name = "max-size")
    @EnableConfigurationProperties(RequestBodyLimitProperties.class)
    static class RequestBodyLimits {
        @Bean
        @ConditionalOnMissingBean(RequestBodyLimitAdvice.class)
        RequestBodyLimitAdvice loadUpRequestBodyLimitAdvice(RequestBodyLimitProperties properties) {
            return new RequestBodyLimitAdvice(properties);
        }
    }

    @Bean
    public WebMvcConfigurer loadUpApiPathPrefix() {
        return new WebMvcConfigurer() {
            @Override
            public void configurePathMatch(PathMatchConfigurer configurer) {
                configurer.addPathPrefix("/api", HandlerTypePredicate.forBasePackage("io.github.loadup.modules"));
            }
        };
    }

    @Bean
    public FilterRegistrationBean<ExecutionContextFilter> loadUpExecutionContextFilter() {
        var registration = new FilterRegistrationBean<>(new ExecutionContextFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setAsyncSupported(true);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<CallDeadlineFilter> loadUpCallDeadlineFilter(
            ObjectProvider<ObjectMapper> objectMapper) {
        var filter = new CallDeadlineFilter(
                objectMapper.getIfAvailable(() -> JsonMapper.builder().build()));
        var registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 6);
        registration.setName("loadUpCallDeadlineFilter");
        registration.setAsyncSupported(true);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        return registration;
    }

    @Bean
    public ApiPathMatcher loadUpApiPathMatcher(InternalApiPathMatcher internalApiPaths) {
        return new ApiPathMatcher(internalApiPaths);
    }

    @Bean
    @ConditionalOnMissingBean(ApiMaskingJson.class)
    public ApiMaskingJson loadUpApiMaskingJson(ObjectMapper objectMapper) {
        return new ApiMaskingJson(objectMapper);
    }

    @Bean
    @Order(100)
    public ServerHttpMessageConvertersCustomizer loadUpMaskingServerConverter(ApiMaskingJson masking) {
        return builder -> builder.withJsonConverter(new JacksonJsonHttpMessageConverter(masking.mapper()));
    }

    @Bean
    @ConditionalOnMissingBean(ApiResponseAdvice.class)
    public ApiResponseAdvice loadUpApiResponseAdvice(
            ApiPathMatcher pathMatcher, ApiMaskingJson masking, ApiResultMetrics resultMetrics) {
        return new ApiResponseAdvice(pathMatcher, masking, resultMetrics);
    }

    @Bean
    @ConditionalOnMissingBean(ApiExceptionHandler.class)
    public ApiExceptionHandler loadUpApiExceptionHandler(ApiPathMatcher matcher) {
        return new ApiExceptionHandler(matcher);
    }

    @Bean
    @ConditionalOnMissingBean(InternalExceptionHandler.class)
    public InternalExceptionHandler loadUpInternalExceptionHandler(ApiPathMatcher matcher) {
        return new InternalExceptionHandler(matcher);
    }

    @Bean
    @ConditionalOnMissingBean(ErrorController.class)
    public ApiErrorController loadUpApiErrorController(ApiPathMatcher pathMatcher, ErrorAttributes errorAttributes) {
        return new ApiErrorController(pathMatcher, errorAttributes);
    }
}
