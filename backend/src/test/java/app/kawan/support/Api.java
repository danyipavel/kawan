package app.kawan.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * Black-box HTTP client for validation tests. One instance = one browser (one session cookie jar).
 * Adds a CSRF token to state-changing requests unless {@link #withoutCsrf()} is used.
 */
public class Api {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockMvc mvc;
    private MockHttpSession session = new MockHttpSession();
    private String remoteAddr = "10.0.0.1";
    private String acceptLanguage;
    private boolean csrfEnabled = true;

    public Api(MockMvc mvc) { this.mvc = mvc; }

    public Api from(String ip) { this.remoteAddr = ip; return this; }
    public Api language(String acceptLanguage) { this.acceptLanguage = acceptLanguage; return this; }
    public Api withoutCsrf() { this.csrfEnabled = false; return this; }
    public Api withCsrf() { this.csrfEnabled = true; return this; }
    public MockHttpSession session() { return session; }
    public Api newSession() { this.session = new MockHttpSession(); return this; }

    public Res get(String path) { return call(MockMvcRequestBuilders.get(path)); }
    public Res delete(String path) { return call(MockMvcRequestBuilders.delete(path)); }
    public Res post(String path) { return post(path, null); }
    public Res post(String path, Object body) { return call(withBody(MockMvcRequestBuilders.post(path), body)); }
    public Res put(String path, Object body) { return call(withBody(MockMvcRequestBuilders.put(path), body)); }

    /** Posts an HTML form (application/x-www-form-urlencoded). */
    public Res form(String path, Map<String, String> fields) {
        MockHttpServletRequestBuilder b = MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_FORM_URLENCODED);
        fields.forEach(b::param);
        return call(b);
    }

    public Res multipart(String path, String fileName, byte[] content, Map<String, String> params) {
        MockMultipartHttpServletRequestBuilder b = MockMvcRequestBuilders.multipart(HttpMethod.POST, path)
            .file(new MockMultipartFile("file", fileName, "text/csv", content));
        params.forEach(b::param);
        return call(b);
    }

    private MockHttpServletRequestBuilder withBody(MockHttpServletRequestBuilder b, Object body) {
        if (body == null) return b;
        return b.contentType(MediaType.APPLICATION_JSON).content(body instanceof String s ? s : JSON.writeValueAsString(body));
    }

    private Res call(org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> b) {
        b.session(session).with(r -> { r.setRemoteAddr(remoteAddr); return r; }).accept(MediaType.APPLICATION_JSON, MediaType.TEXT_HTML, MediaType.ALL);
        if (acceptLanguage != null) b.header("Accept-Language", acceptLanguage);
        if (csrfEnabled) b.with(csrf());
        try {
            MvcResult result = mvc.perform(b).andReturn();
            var s = result.getRequest().getSession(false);
            if (s instanceof MockHttpSession ms) session = ms;
            return new Res(result.getResponse());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Response wrapper. */
    public static final class Res {
        private final MockHttpServletResponse response;
        private final String body;
        Res(MockHttpServletResponse response) {
            this.response = response;
            try { this.body = response.getContentAsString(StandardCharsets.UTF_8); } catch (Exception e) { throw new IllegalStateException(e); }
        }
        public int status() { return response.getStatus(); }
        public String body() { return body; }
        public String header(String name) { return response.getHeader(name); }
        public String contentType() { return response.getContentType(); }
        public <T> T json(String path) { return JsonPath.read(body, path); }
        public String str(String path) { Object v = json(path); return v == null ? null : v.toString(); }
        public String code() { return body.isEmpty() ? null : str("$.code"); }
        public Res expect(int status) {
            if (status() != status) throw new AssertionError("expected HTTP " + status + " but was " + status() + ": " + body);
            return this;
        }
        @Override public String toString() { return status() + " " + body; }
    }
}
