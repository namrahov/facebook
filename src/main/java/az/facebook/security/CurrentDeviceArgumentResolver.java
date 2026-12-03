package az.facebook.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

@Component
public class CurrentDeviceArgumentResolver implements HandlerMethodArgumentResolver {

    private final CurrentDeviceProvider currentDeviceProvider;

    public CurrentDeviceArgumentResolver(CurrentDeviceProvider currentDeviceProvider) {
        this.currentDeviceProvider = currentDeviceProvider;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        Class<?> type = parameter.getParameterType();
        return parameter.hasParameterAnnotation(CurrentDevice.class)
                && (type == long.class || type == Long.class);
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        if (request == null) {
            throw new IllegalStateException("@CurrentDevice requires a servlet request");
        }
        return currentDeviceProvider.requireDeviceId(request);
    }
}
