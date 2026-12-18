package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService.Target;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.GoogleConnectionService.Provider;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecretCipher;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.Base64;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GoogleConnectionServiceTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final SecretCipher cipher = new SecretCipher("env:" + Base64.getEncoder().encodeToString(new byte[32]));
    private final GoogleConnectionService google = new GoogleConnectionService(cipher, JsonMapper.shared(), builder,
            "client", "secret", "https://app.example/callback");
    private final Target target = new Target(UUID.randomUUID(), UUID.randomUUID(), null, "inbox");

    @Test
    void consentIsBoundToTheActorScopeAndNameAndRefreshStaysServerSide() throws Exception {
        var params = UriComponentsBuilder.fromUriString(google.authorize(target, Provider.GMAIL)).build().getQueryParams();
        assertEquals("S256", params.getFirst("code_challenge_method"));
        assertTrue(params.getFirst("scope").contains("gmail.readonly"));
        String state = params.getFirst("state");
        var other = new Target(UUID.randomUUID(), target.organizationId(), null, "inbox");
        var project = new Target(target.userId(), target.organizationId(), UUID.randomUUID(), "inbox");
        assertThrows(GendoxException.class, () -> google.exchange(other, state, "code"));
        assertThrows(GendoxException.class, () -> google.exchange(project, state, "code"));
        assertThrows(GendoxException.class, () -> google.exchange(target, "tampered", "code"));
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(content().string(containsString("code_verifier=")))
                .andExpect(content().string(containsString("grant_type=authorization_code")))
                .andRespond(withSuccess("{\"access_token\":\"first\",\"refresh_token\":\"offline\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(content().string(containsString("refresh_token=offline")))
                .andRespond(withSuccess("{\"access_token\":\"second\"}", MediaType.APPLICATION_JSON));
        var grant = google.exchange(target, state, "code");
        assertEquals(Provider.GMAIL, grant.provider());
        assertEquals("second", google.refresh(grant.refresh()));
        server.verify();
    }

    @Test
    void consentRequiresEncryptedStorage() {
        var disabled = new GoogleConnectionService(new SecretCipher(""), JsonMapper.shared(), builder,
                "client", "secret", "https://app.example/callback");
        assertThrows(GendoxException.class, () -> disabled.authorize(target, Provider.DRIVE));
    }
}
