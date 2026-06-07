package com.crediteval.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class HttpClientConfig {

    /**
     * RestTemplate for the OpenAI client, with bounded connect/read timeouts so a
     * stalled socket fails fast into the schema-retry loop and, if it persists, the
     * Resilience4j circuit breaker — rather than blocking the request thread
     * indefinitely (a no-timeout client can hang a worker for hours on a single
     * dropped connection).
     *
     * Injected (rather than built inside OpenAiClient) so tests can bind a
     * MockRestServiceServer to it and exercise the retry/parse/cost paths offline.
     */
    @Bean
    public RestTemplate openAiRestTemplate() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(45_000);
        return new RestTemplate(factory);
    }
}
