package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService.Target;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecretCipher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.commons.codec.digest.DigestUtils.sha256;

@Service
public class GoogleConnectionService {
    public enum Provider {
        GMAIL("gmail", Set.of("search_threads", "get_thread", "get_message")),
        DRIVE("drive", Set.of("search_files", "get_file_metadata", "read_file_content", "list_recent_files", "list_file_revisions"));

        final URI endpoint;
        final String scope;
        final Set<String> reads;

        Provider(String service, Set<String> reads) {
            this.endpoint = URI.create("https://" + service + "mcp.googleapis.com/mcp/v1");
            this.scope = "https://www.googleapis.com/auth/" + service + ".readonly";
            this.reads = reads;
        }
    }

    private record State(Target target, Provider provider, long expires, String verifier) {}
    private record Tokens(String access_token, String refresh_token) {}
    record Grant(Provider provider, String access, String refresh) {}

    private final SecretCipher cipher;
    private final ObjectMapper mapper;
    private final String clientId;
    private final String secret;
    private final String redirect;
    private final RestClient client;
    private final SecureRandom random = new SecureRandom();

    public GoogleConnectionService(SecretCipher cipher, ObjectMapper mapper, RestClient.Builder builder,
                                   @Value("${gendox.google.client-id:}") String clientId,
                                   @Value("${gendox.google.client-secret:}") String secret,
                                   @Value("${gendox.google.redirect-uri:}") String redirect) {
        this.cipher = cipher;
        this.mapper = mapper;
        this.clientId = clientId;
        this.secret = secret;
        this.redirect = redirect;
        this.client = builder.clone().build();
    }

    public String authorize(Target target, Provider provider) throws GendoxException {
        requireConfigured();
        if (provider == null) throw invalidState();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String verifier = encoder.encodeToString(bytes);
        var state = new State(target, provider, Instant.now().plusSeconds(600).getEpochSecond(), verifier);
        String sealed = cipher.encrypt(mapper.writeValueAsString(state));
        return UriComponentsBuilder.fromUriString("https://accounts.google.com/o/oauth2/v2/auth")
                .queryParam("client_id", clientId).queryParam("redirect_uri", "{redirect}")
                .queryParam("response_type", "code").queryParam("access_type", "offline").queryParam("prompt", "consent")
                .queryParam("scope", provider.scope).queryParam("state", encoder.encodeToString(sealed.getBytes(UTF_8)))
                .queryParam("code_challenge_method", "S256").queryParam("code_challenge", encoder.encodeToString(sha256(verifier)))
                .encode().buildAndExpand(redirect).toUriString();
    }

    Grant exchange(Target target, String state, String code) throws GendoxException {
        requireConfigured();
        State saved;
        try {
            String sealed = new String(Base64.getUrlDecoder().decode(state), UTF_8);
            if (SecretCipher.keyIdOf(sealed) == null) throw invalidState();
            saved = mapper.readValue(cipher.decrypt(sealed), State.class);
        } catch (RuntimeException e) {
            throw invalidState();
        }
        if (!target.equals(saved.target()) || Instant.now().getEpochSecond() >= saved.expires() || !StringUtils.hasText(code)) {
            throw invalidState();
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.set("grant_type", "authorization_code");
        form.set("code", code);
        form.set("code_verifier", saved.verifier());
        form.set("redirect_uri", redirect);
        var tokens = token(form);
        if (!StringUtils.hasText(tokens.refresh_token())) throw authorizationFailed();
        return new Grant(saved.provider(), tokens.access_token(), tokens.refresh_token());
    }

    String refresh(String refreshToken) throws GendoxException {
        requireConfigured();
        var form = new LinkedMultiValueMap<String, String>();
        form.set("grant_type", "refresh_token");
        form.set("refresh_token", refreshToken);
        return token(form).access_token();
    }

    private Tokens token(LinkedMultiValueMap<String, String> form) throws GendoxException {
        form.set("client_id", clientId);
        form.set("client_secret", secret);
        try {
            var tokens = client.post().uri("https://oauth2.googleapis.com/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(Tokens.class);
            if (tokens == null || !StringUtils.hasText(tokens.access_token())) throw authorizationFailed();
            return tokens;
        } catch (RuntimeException e) {
            throw authorizationFailed();
        }
    }

    private void requireConfigured() throws GendoxException {
        if (cipher.currentKeyId() == null || !StringUtils.hasText(clientId) || !StringUtils.hasText(secret)
                || !StringUtils.hasText(redirect)) {
            throw new GendoxException("GOOGLE_NOT_CONFIGURED", "Configure encryption and Google OAuth first.", HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private static GendoxException invalidState() {
        return new GendoxException("INVALID_GOOGLE_AUTHORIZATION", "Start Google authorization again.", HttpStatus.BAD_REQUEST);
    }

    private static GendoxException authorizationFailed() {
        return new GendoxException("GOOGLE_AUTHORIZATION_FAILED", "Could not authorize Google access.", HttpStatus.BAD_GATEWAY);
    }
}
