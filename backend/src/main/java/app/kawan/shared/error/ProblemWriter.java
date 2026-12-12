package app.kawan.shared.error;

import app.kawan.shared.web.CorrelationId;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes {@code application/problem+json}: {@code code}, {@code title}, {@code status}, {@code correlationId} and,
 * for {@code VALIDATION_FAILED} only, {@code fields}. Used by the exception handler and by the security filters.
 */
@Component
public class ProblemWriter {
    public static final String PROBLEM_JSON = "application/problem+json";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public Map<String, Object> body(ErrorCode code, List<String> fields, HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("code", code.name());
        body.put("title", code.title());
        body.put("status", code.status().value());
        body.put("correlationId", CorrelationId.of(request));
        if (code == ErrorCode.VALIDATION_FAILED) body.put("fields", fields == null ? List.of() : fields);
        return body;
    }

    public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code, List<String> fields)
        throws IOException {
        if (response.isCommitted()) return;
        response.resetBuffer();
        response.setStatus(code.status().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(PROBLEM_JSON);
        response.getOutputStream().write(JSON.writeValueAsBytes(body(code, fields, request)));
        response.flushBuffer();
    }

    public void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code) throws IOException {
        write(request, response, code, List.of());
    }
}
