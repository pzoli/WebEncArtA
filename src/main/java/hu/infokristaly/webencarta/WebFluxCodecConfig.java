package hu.infokristaly.webencarta;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.http.codec.multipart.PartEventHttpMessageReader;
import org.springframework.web.reactive.config.WebFluxConfigurer;

@Configuration
public class WebFluxCodecConfig implements WebFluxConfigurer {

    private static final long MAX_FILE_SIZE = 1024L * 1024 * 1024; // 1 GB

    @Override
    public void configureHttpMessageCodecs(ServerCodecConfigurer configurer) {
        PartEventHttpMessageReader partEventReader = new PartEventHttpMessageReader();
        partEventReader.setMaxPartSize(MAX_FILE_SIZE);
        partEventReader.setMaxInMemorySize(256 * 1024); // 256 KB szöveges mezőkhöz
        partEventReader.setMaxParts(20);
        configurer.customCodecs().register(partEventReader);
    }
}