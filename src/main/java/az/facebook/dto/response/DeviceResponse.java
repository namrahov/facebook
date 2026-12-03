package az.facebook.dto.response;

import az.facebook.entity.DeviceEntity;

import java.time.Instant;

/** {@code id} is a string (Snowflake); the client sends it back as X-Device-Id. */
public record DeviceResponse(String id, String name, Instant createdAt) {

    public static DeviceResponse from(DeviceEntity device) {
        return new DeviceResponse(String.valueOf(device.getId()), device.getName(), device.getCreatedAt());
    }
}
