package app.kawan.shared.error;

import java.util.List;

/**
 * The only exception type for expected failures. Rendered as {@code application/problem+json} (API paths) or as
 * the HTML error page (page paths) by {@link ApiExceptionHandler}. Never put values or personal data into it:
 * the response carries the code, a fixed title and, for {@code VALIDATION_FAILED}, field names only.
 */
public class ApiException extends RuntimeException {
    private final ErrorCode code;
    private final List<String> fields;

    public ApiException(ErrorCode code) {
        this(code, List.of());
    }

    private ApiException(ErrorCode code, List<String> fields) {
        super(code.name(), null, false, false);
        this.code = code;
        this.fields = List.copyOf(fields);
    }

    /** 422 VALIDATION_FAILED naming the offending JSON fields (body names, not values). */
    public static ApiException validation(List<String> fields) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, fields);
    }

    public static ApiException validation(String... fields) {
        return validation(List.of(fields));
    }

    public static ApiException notFound() { return new ApiException(ErrorCode.NOT_FOUND); }

    public static ApiException forbidden() { return new ApiException(ErrorCode.FORBIDDEN); }

    public ErrorCode code() { return code; }

    public List<String> fields() { return fields; }
}
