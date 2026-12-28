package hu.infokristaly.webencarta;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Duration;

@Service
public class GoogleRecaptchaVerifier {
    private static final Logger log = LoggerFactory.getLogger(GoogleRecaptchaVerifier.class);
    private static final String SITEVERIFY_URL = "https://www.google.com/recaptcha/api/siteverify";

    private final WebClient webClient;
    private final String secret;

    public GoogleRecaptchaVerifier(@Value("${recaptcha.secret:}") String secret) {
        this.webClient = WebClient.create();
        this.secret = secret;
    }

    public Mono<Void> verify(String token) {
        if (token == null || token.isBlank()) {
            return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN, "Hiányzó reCAPTCHA token"));
        }
        if (secret.isBlank()) {
            log.error("A reCAPTCHA ellenőrzéshez hiányzik a RECAPTCHA_SECRET környezeti változó.");
            return Mono.error(new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "A reCAPTCHA ellenőrzés nincs konfigurálva"
            ));
        }

        return webClient.post()
                .uri(SITEVERIFY_URL)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData("secret", secret).with("response", token))
                .retrieve()
                .bodyToMono(VerificationResponse.class)
                .timeout(Duration.ofSeconds(5))
                .flatMap(response -> response.success()
                        ? Mono.<Void>empty()
                        : Mono.<Void>error(new ResponseStatusException(
                                HttpStatus.FORBIDDEN,
                                "A reCAPTCHA ellenőrzés sikertelen"
                        )))
                .onErrorMap(error -> {
                    if (error instanceof ResponseStatusException) {
                        return error;
                    }
                    log.warn("A Google reCAPTCHA ellenőrző szolgáltatás nem érhető el.", error);
                    return new ResponseStatusException(
                            HttpStatus.SERVICE_UNAVAILABLE,
                            "A reCAPTCHA ellenőrzése jelenleg nem érhető el",
                            error
                    );
                });
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record VerificationResponse(boolean success) {}
}
