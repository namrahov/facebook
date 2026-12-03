package az.facebook.entity;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * Base for entities whose id is assigned by Snowflake before save(). Spring Data would see the non-null id,
 * treat the entity as existing and call merge() (an extra SELECT); the flag makes save() call persist() instead.
 */
@MappedSuperclass
public abstract class SnowflakeEntity implements Persistable<Long> {

    @Transient
    private boolean isNew = true;

    @PostPersist
    @PostLoad
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }
}
