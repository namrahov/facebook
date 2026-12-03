package az.facebook.dto.response;

import java.util.List;
import java.util.function.Function;

/**
 * One page of a cursor-paginated list — the counterpart of Spring's {@code Page<T>} for offset pagination.
 * <ul>
 *   <li>{@code items}: this page.</li>
 *   <li>{@code nextCursor}: opaque token for the next page; pass it back as {@code ?cursor=}. Null on the last page.</li>
 *   <li>{@code hasNext}: whether there is a next page.</li>
 * </ul>
 * Deliberately no {@code totalElements} / {@code totalPages}: counting the whole list is exactly the cost cursor
 * pagination avoids, and "page 37 of 120" means nothing in a list that keeps growing.
 */
public record CursorPageResponse<T>(List<T> items, String nextCursor, boolean hasNext) {

    public <R> CursorPageResponse<R> map(Function<T, R> mapper) {
        return new CursorPageResponse<>(items.stream().map(mapper).toList(), nextCursor, hasNext);
    }
}
