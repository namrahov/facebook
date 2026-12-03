package az.facebook.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Injects the calling device's id (from {@code X-Device-Id}) into a controller method parameter of type
 * {@code long}/{@code Long}. Only the header's format is checked here; whether the device belongs to the current
 * user is checked by the service that uses it.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CurrentDevice {
}
