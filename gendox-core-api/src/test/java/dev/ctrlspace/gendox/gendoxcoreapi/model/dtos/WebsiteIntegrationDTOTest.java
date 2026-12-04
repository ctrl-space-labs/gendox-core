package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebsiteIntegrationDTOTest {

    @Test
    void theApiKeyNeverAppearsWhenTheDtoIsPrinted() {
        WebsiteIntegrationDTO dto = WebsiteIntegrationDTO.builder()
                .domain("https://shop.example.com")
                .apiKey(new WebsiteIntegrationDTO.ApiKeyDTO("secret-key-value"))
                .build();

        assertTrue(dto.toString().contains("shop.example.com"));
        assertFalse(dto.toString().contains("secret-key-value"));
        assertFalse(dto.getApiKey().toString().contains("secret-key-value"));
    }
}
