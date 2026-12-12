package app.kawan.shared.error;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects invalid field names for one request and throws a single {@code 422 VALIDATION_FAILED}.
 *
 * <pre>
 * FieldErrors errors = new FieldErrors();
 * errors.check(Text.length(name) between 1 and 80, "name");
 * errors.throwIfAny();
 * </pre>
 */
public final class FieldErrors {
    private final List<String> fields = new ArrayList<>();

    /** Records {@code field} as invalid unless {@code valid}. */
    public FieldErrors check(boolean valid, String field) {
        if (!valid) add(field);
        return this;
    }

    public FieldErrors add(String field) {
        if (!fields.contains(field)) fields.add(field);
        return this;
    }

    public boolean isEmpty() { return fields.isEmpty(); }

    public List<String> fields() { return List.copyOf(fields); }

    public void throwIfAny() {
        if (!fields.isEmpty()) throw ApiException.validation(fields);
    }
}
