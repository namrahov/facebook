package az.facebook.service;

import az.facebook.entity.UserEntity;
import az.facebook.repository.UserRepository;
import az.facebook.util.SnowflakeIdGenerator;

import java.util.Collection;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserService {

    private final UserRepository users;
    private final SnowflakeIdGenerator ids;

    public UserService(UserRepository users, SnowflakeIdGenerator ids) {
        this.users = users;
        this.ids = ids;
    }

    public UserEntity create(String username, String displayName) {
        try {
            // No "SELECT then INSERT" check: two concurrent requests could both pass it.
            // The unique index on lower(username) is the real guard; saveAndFlush makes it fail inside this try.
            return users.saveAndFlush(new UserEntity(ids.nextId(), username, displayName.strip()));
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already taken");
        }
    }

    public UserEntity get(long id) {
        return users.findById(id).orElseThrow(UserService::notFound);
    }

    public void requireAllExist(Collection<Long> ids) {
        if (users.findAllById(ids).size() != ids.size()) {
            throw notFound();
        }
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
    }
}
