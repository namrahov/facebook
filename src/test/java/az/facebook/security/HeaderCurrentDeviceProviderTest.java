package az.facebook.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class HeaderCurrentDeviceProviderTest {

    private final HeaderCurrentDeviceProvider provider = new HeaderCurrentDeviceProvider();

    @Test
    void returnsDeviceIdFromHeader() {
        assertThat(provider.requireDeviceId(requestWith(" 121833443339272192 "))).isEqualTo(121833443339272192L);
    }

    @Test
    void rejectsMissingHeader() {
        assertBadRequest(new MockHttpServletRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "iphone", "0", "-5", "1.5", "99999999999999999999"})
    void rejectsInvalidHeader(String value) {
        assertBadRequest(requestWith(value));
    }

    private static MockHttpServletRequest requestWith(String value) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HeaderCurrentDeviceProvider.HEADER, value);
        return request;
    }

    private void assertBadRequest(MockHttpServletRequest request) {
        assertThatThrownBy(() -> provider.requireDeviceId(request))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
