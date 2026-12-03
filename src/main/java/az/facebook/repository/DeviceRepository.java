package az.facebook.repository;

import az.facebook.entity.DeviceEntity;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DeviceRepository extends JpaRepository<DeviceEntity, Long> {

    boolean existsByIdAndUserId(long id, long userId);

    List<DeviceEntity> findByUserIdOrderByIdAsc(long userId);
}
