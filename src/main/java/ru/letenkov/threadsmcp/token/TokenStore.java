package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.util.Optional;

/** Exclusive access to the persisted state of one configured account. */
public interface TokenStore extends AutoCloseable {
    /** Empty only when no state file exists. */
    Optional<TokenState> load() throws IOException;

    /** The caller must verify the candidate's account before saving. */
    void save(TokenState state) throws IOException;

    @Override
    void close() throws IOException;
}
