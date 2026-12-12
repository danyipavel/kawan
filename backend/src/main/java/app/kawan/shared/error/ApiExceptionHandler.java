package app.kawan.shared.error;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;

/**
 * Renders every failure without values, SQL or stack traces: {@code application/problem+json} on API paths
 * ({@code /api/**}, {@code /actuator/**}), the HTML error page ({@code templates/error-page.html}, with the shared
 * layout and footer) everywhere else.
 */
@ControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ProblemWriter problems;

    public ApiExceptionHandler(ProblemWriter problems) {
        this.problems = problems;
    }

    @ExceptionHandler(ApiException.class)
    ModelAndView api(ApiException e, HttpServletRequest request) {
        return render(request, e.code(), e.fields());
    }

    @ExceptionHandler(BindException.class) // includes MethodArgumentNotValidException
    ModelAndView bind(BindException e, HttpServletRequest request) {
        List<String> fields = new ArrayList<>();
        for (FieldError fe : e.getBindingResult().getFieldErrors()) {
            if (!fields.contains(fe.getField())) fields.add(fe.getField());
        }
        e.getBindingResult().getGlobalErrors().forEach(g -> { if (!fields.contains(g.getObjectName())) fields.add(g.getObjectName()); });
        return render(request, ErrorCode.VALIDATION_FAILED, fields);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ModelAndView methodValidation(HandlerMethodValidationException e, HttpServletRequest request) {
        List<String> fields = new ArrayList<>();
        e.getParameterValidationResults().forEach(r -> {
            String name = r.getMethodParameter().getParameterName();
            if (name != null && !fields.contains(name)) fields.add(name);
        });
        return render(request, ErrorCode.VALIDATION_FAILED, fields);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ModelAndView unreadable(HttpMessageNotReadableException e, HttpServletRequest request) {
        List<String> fields = new ArrayList<>();
        Throwable t = e.getCause();
        while (t != null) {
            if (t instanceof JacksonException je && !je.getPath().isEmpty()) {
                StringBuilder path = new StringBuilder();
                for (JacksonException.Reference ref : je.getPath()) {
                    if (ref.getPropertyName() != null) {
                        if (!path.isEmpty()) path.append('.');
                        path.append(ref.getPropertyName());
                    }
                }
                if (!path.isEmpty()) fields.add(path.toString());
                break;
            }
            t = t.getCause();
        }
        return render(request, ErrorCode.VALIDATION_FAILED, fields);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ModelAndView typeMismatch(MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        // A malformed ID in the path cannot name an existing record.
        if (e.getParameter().hasParameterAnnotation(org.springframework.web.bind.annotation.PathVariable.class)) {
            return render(request, ErrorCode.NOT_FOUND, List.of());
        }
        return render(request, ErrorCode.VALIDATION_FAILED, List.of(e.getName()));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    ModelAndView missingParameter(MissingServletRequestParameterException e, HttpServletRequest request) {
        return render(request, ErrorCode.VALIDATION_FAILED, List.of(e.getParameterName()));
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    ModelAndView missingPart(MissingServletRequestPartException e, HttpServletRequest request) {
        return render(request, ErrorCode.VALIDATION_FAILED, List.of(e.getRequestPartName()));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class, MissingPathVariableException.class})
    ModelAndView notFound(Exception e, HttpServletRequest request) {
        return render(request, ErrorCode.NOT_FOUND, List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ModelAndView method(HttpRequestMethodNotSupportedException e, HttpServletRequest request) {
        return render(request, ErrorCode.METHOD_NOT_ALLOWED, List.of());
    }

    @ExceptionHandler({HttpMediaTypeNotSupportedException.class, HttpMediaTypeNotAcceptableException.class})
    ModelAndView mediaType(Exception e, HttpServletRequest request) {
        return render(request, ErrorCode.UNSUPPORTED_MEDIA_TYPE, List.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ModelAndView tooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        return render(request, ErrorCode.FILE_TOO_LARGE, List.of());
    }

    @ExceptionHandler(AccessDeniedException.class)
    ModelAndView denied(AccessDeniedException e, HttpServletRequest request) {
        return render(request, ErrorCode.FORBIDDEN, List.of());
    }

    @ExceptionHandler(Exception.class)
    ModelAndView unexpected(Exception e, HttpServletRequest request) {
        // Never log exception messages: driver and constraint messages can contain values (NFR-003).
        log.error("Unexpected failure {}", SafeThrowables.describe(e));
        return render(request, ErrorCode.INTERNAL_ERROR, List.of());
    }

    private ModelAndView render(HttpServletRequest request, ErrorCode code, List<String> fields) {
        if (ErrorPages.wantsHtml(request)) {
            return ErrorPages.page(code);
        }
        ModelAndView mav = new ModelAndView((model, req, res) -> problems.write(req, res, code, fields));
        mav.setStatus(code.status());
        return mav;
    }
}
