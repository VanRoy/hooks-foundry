package com.github.vanroy.hooksfoundry.infrastructure;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;

@Configuration(proxyBeanMethods = false)
public class RestClientConfiguration {

    @Bean
    RestClient restClient(DeliveryProperties properties) {
        DeliveryProperties.Http http = properties.getHttp();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(http.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(http.getReadTimeout());
        return RestClient.builder()
                .requestFactory(requestFactory)
                .defaultHeader("User-Agent", "HooksFoundry")
                .build();
    }
}
