package dev.ctrlspace.gendox.gendoxcoreapi.utils;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.CompletionResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.AiModelApiAdapterService;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiModelUtilsRetryTest {

    final AiModelUtils utils = new AiModelUtils();
    final AiModel model = new AiModel();
    final CompletionResponse answer = new CompletionResponse();

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(utils, "completionRetryAttempts", 3);
        ReflectionTestUtils.setField(utils, "completionRetryDelayMs", 0L);
        model.setModel("tuned-model");
    }

    @Test
    void serverErrors_areSentAgain_untilTheProviderAnswers() throws Exception {
        AtomicInteger calls = new AtomicInteger();

        CompletionResponse response = AiModelUtils.askWithRetry(model, false, 3, 0, () -> {
            if (calls.incrementAndGet() < 3) {
                throw error(calls.get() == 1 ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.INTERNAL_SERVER_ERROR);
            }
            return answer;
        });

        assertSame(answer, response);
        assertEquals(3, calls.get());
    }

    @Test
    void rateLimit_isSentAgain() throws Exception {
        AtomicInteger calls = new AtomicInteger();

        AiModelUtils.askWithRetry(model, false, 3, 0, () -> {
            if (calls.incrementAndGet() == 1) {
                throw error(HttpStatus.TOO_MANY_REQUESTS);
            }
            return answer;
        });

        assertEquals(2, calls.get());
    }

    @Test
    void lastError_isThrown_whenEveryCallFails() {
        AtomicInteger calls = new AtomicInteger();

        RestClientResponseException thrown = assertThrows(RestClientResponseException.class,
                () -> AiModelUtils.askWithRetry(model, false, 3, 0, () -> {
                    calls.incrementAndGet();
                    throw error(HttpStatus.SERVICE_UNAVAILABLE);
                }));

        assertEquals(503, thrown.getStatusCode().value());
        assertEquals(3, calls.get());
    }

    @Test
    void zeroAttempts_stillMakesOneCall() {
        AtomicInteger calls = new AtomicInteger();

        assertThrows(HttpServerErrorException.class, () -> AiModelUtils.askWithRetry(model, false, 0, 0, () -> {
            calls.incrementAndGet();
            throw error(HttpStatus.SERVICE_UNAVAILABLE);
        }));

        assertEquals(1, calls.get());
    }

    @Test
    void badRequest_isNotSentAgain() {
        AtomicInteger calls = new AtomicInteger();

        assertThrows(HttpClientErrorException.class, () -> AiModelUtils.askWithRetry(model, false, 3, 0, () -> {
            calls.incrementAndGet();
            throw error(HttpStatus.BAD_REQUEST);
        }));

        assertEquals(1, calls.get());
    }

    @Test
    void streamedCompletion_isNotSentAgain() {
        AtomicInteger calls = new AtomicInteger();

        assertThrows(HttpServerErrorException.class, () -> AiModelUtils.askWithRetry(model, true, 3, 0, () -> {
            calls.incrementAndGet();
            throw error(HttpStatus.SERVICE_UNAVAILABLE);
        }));

        assertEquals(1, calls.get());
    }

    @Test
    void askCompletion_sendsTheRequestAgainThroughTheAdapter() throws Exception {
        AiModelApiAdapterService adapter = mock(AiModelApiAdapterService.class);
        when(adapter.supports("OPENAI_API")).thenReturn(true);
        when(adapter.askCompletion(any(), any(), any(), any(), any(), any(), any(), any(), isNull()))
                .thenThrow(error(HttpStatus.SERVICE_UNAVAILABLE))
                .thenReturn(answer);
        ReflectionTestUtils.setField(utils, "aiModelApiAdapterServices", List.of(adapter));
        Type apiType = new Type();
        apiType.setName("OPENAI_API");
        model.setApiType(apiType);

        CompletionResponse response = utils.askCompletion(List.of(), "agent", model, null, "key", List.of(), "auto", null, null);

        assertSame(answer, response);
        verify(adapter, times(2)).askCompletion(any(), any(), any(), any(), any(), any(), any(), any(), isNull());
    }

    private static RestClientResponseException error(HttpStatus status) {
        return status.is5xxServerError()
                ? HttpServerErrorException.create(status, status.getReasonPhrase(), new HttpHeaders(), new byte[0], null)
                : HttpClientErrorException.create(status, status.getReasonPhrase(), new HttpHeaders(), new byte[0], null);
    }
}
