package ru.letenkov.threadsmcp.client;

/** The MCP call key and the outbound request must use the same effective arguments. */
public final class ReadDefaults {
    public static final int LIMIT = 25;
    public static final String SEARCH_MODE = "KEYWORD";
    public static final String SEARCH_TYPE = "RECENT";

    private ReadDefaults() {}

    public static String searchQuery(String query) {
        return query.strip();
    }
}
