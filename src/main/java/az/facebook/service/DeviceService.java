package az.facebook.service;

import az.facebook.entity.DeviceEntity;
import az.facebook.repository.DeviceRepository;
import az.facebook.util.SnowflakeIdGenerator;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DeviceService {

    private final DeviceRepository devices;
    private final SnowflakeIdGenerator ids;

    public DeviceService(DeviceRepository devices, SnowflakeIdGenerator ids) {
        this.devices = devices;
        this.ids = ids;
    }

    /** A device registers once (e.g. at login) and sends the returned id as X-Device-Id from then on. */
    public DeviceEntity register(long userId, String name) {
        return devices.saveAndFlush(new DeviceEntity(ids.nextId(), userId, name.strip()));
    }

    public List<DeviceEntity> listForUser(long userId) {
        return devices.findByUserIdOrderByIdAsc(userId);
    }

    /** 404 for both "no such device" and "someone else's device": a user can only acknowledge for their own. */
    public void requireOwned(long deviceId, long userId) {
        if (!devices.existsByIdAndUserId(deviceId, userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found");
        }
    }
}
