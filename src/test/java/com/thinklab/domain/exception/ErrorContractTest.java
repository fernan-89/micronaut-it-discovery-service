package com.thinklab.domain.exception;

import com.thinklab.infrastructure.adapter.in.web.handler.ViolationsProblemExtension;
import com.thinklab.kit.web.GlobalExceptionHandler;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorContractTest {

    private GlobalExceptionHandler exceptionHandler;
    private HttpRequest<?> request;
    private HttpHeaders headers;

    @BeforeEach
    void setUp() {
        exceptionHandler = new GlobalExceptionHandler(List.of(new ViolationsProblemExtension()));
        request = Mockito.mock(HttpRequest.class);
        headers = Mockito.mock(HttpHeaders.class);
        Mockito.when(request.getPath()).thenReturn("/it-discovery/v1/test");
        Mockito.when(request.getAttribute(Mockito.eq("traceId"), Mockito.eq(String.class))).thenReturn(Optional.empty());
        Mockito.when(request.getHeaders()).thenReturn(headers);
        Mockito.when(headers.get("X-Trace-Id")).thenReturn(null);
    }

    private Map<String, Object> assertProblem(HttpResponse<Map<String, Object>> response, HttpStatus status, String code) {
        assertNotNull(response);
        assertEquals(status, response.getStatus());
        Map<String, Object> body = response.body();
        assertNotNull(body);
        assertEquals(status.getCode(), body.get("status"));
        assertEquals(code, body.get("error_code"));
        assertEquals("/it-discovery/v1/test", body.get("instance"));
        assertNotNull(body.get("timestamp"));
        assertNotNull(body.get("title"));
        assertNotNull(body.get("type"));
        return body;
    }

    @Test
    @DisplayName("DiscoveredItemNotFoundException maps to 404 with ERR-DSC-00404")
    void notFound() {
        UUID id = UUID.randomUUID();

        Map<String, Object> body = assertProblem(exceptionHandler.handle(request, new DiscoveredItemNotFoundException(id)),
                HttpStatus.NOT_FOUND, "ERR-DSC-00404");

        assertTrue(body.get("detail").toString().contains(id.toString()));
        assertEquals("https://api.thinklab.com/errors/err-dsc-00404", body.get("type"));
    }

    @Test
    @DisplayName("DuplicateDiscoveredItemException maps to 409 with ERR-DSC-00409")
    void conflict() {
        assertProblem(exceptionHandler.handle(request, new DuplicateDiscoveredItemException("dup")), HttpStatus.CONFLICT, "ERR-DSC-00409");
    }

    @Test
    @DisplayName("InvalidDiscoveredItemStatusException maps to 409 Conflict with ERR-DSC-00409")
    void stateConflictIs409() {
        Map<String, Object> body = assertProblem(exceptionHandler.handle(request, new InvalidDiscoveredItemStatusException("Illegal transition")),
                HttpStatus.CONFLICT, "ERR-DSC-00409");

        assertEquals("Illegal transition", body.get("detail"));
    }

    @Test
    @DisplayName("PromotionValidationException maps to 422 with ERR-DSC-00422 and carries the relayed violations list")
    void promotionValidation() {
        Map<String, Object> body = assertProblem(
                exceptionHandler.handle(request, new PromotionValidationException("Schema violated", java.util.List.of("$.cpu: is missing"))),
                HttpStatus.UNPROCESSABLE_ENTITY, "ERR-DSC-00422");

        assertEquals(java.util.List.of("$.cpu: is missing"), body.get("violations"));
    }

    @Test
    @DisplayName("DiscoveredItemNotFoundException also accepts a message of its own")
    void withItsOwnMessage() {
        assertProblem(exceptionHandler.handle(request, new DiscoveredItemNotFoundException("x")), HttpStatus.NOT_FOUND, "ERR-DSC-00404");
    }
}
