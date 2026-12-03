package az.facebook.controller;

import az.facebook.dto.request.RegisterDeviceRequest;
import az.facebook.dto.response.DeviceResponse;
import az.facebook.security.CurrentUser;
import az.facebook.service.DeviceService;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/devices")
public class DeviceController {

    private final DeviceService devices;

    public DeviceController(DeviceService devices) {
        this.devices = devices;
    }

    /** Registers the calling device; send the returned id as X-Device-Id from then on. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DeviceResponse register(@CurrentUser long userId, @Valid @RequestBody RegisterDeviceRequest request) {
        return DeviceResponse.from(devices.register(userId, request.name()));
    }

    @GetMapping
    public List<DeviceResponse> mine(@CurrentUser long userId) {
        return devices.listForUser(userId).stream().map(DeviceResponse::from).toList();
    }
}
