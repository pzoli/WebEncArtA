package hu.infokristaly.webencarta;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.CorsRegistry;
import org.springframework.web.reactive.config.WebFluxConfigurer;

@Configuration
public class UploadCorsConfiguration implements WebFluxConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/upload")
                .allowedOrigins(
                        "http://localhost:4200",
                        "https://0crypt.exprog.hu",
                        "https://0crypt.exprog.hu:4200",
                        "https://integrity.exprog.hu:4200"
                )
                .allowedMethods("POST","GET","OPTIONS")
                .allowedHeaders("Accept", "Content-Type")
                .allowCredentials(true)
                .maxAge(3600);
        registry.addMapping("/api/upload")
                .allowedOrigins(
                        "http://localhost:4200",
                        "https://0crypt.exprog.hu",
                        "https://0crypt.exprog.hu:4200",
                        "https://integrity.exprog.hu:4200"
                )
                .allowedMethods("POST", "GET", "OPTIONS")
                .allowedHeaders("Accept", "Content-Type")
                .allowCredentials(true)
                .maxAge(3600);
        registry.addMapping("/download/**")
                .allowedOrigins(
                        "http://localhost:4200",
                        "https://0crypt.exprog.hu",
                        "https://0crypt.exprog.hu:4200",
                        "https://integrity.exprog.hu:4200"
                )
                .allowedMethods("GET", "OPTIONS")
                .allowedHeaders("Accept", "X-User-Password")
                .exposedHeaders("Content-Disposition")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
