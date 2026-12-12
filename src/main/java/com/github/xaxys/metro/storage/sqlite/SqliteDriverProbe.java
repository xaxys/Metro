package com.github.xaxys.metro.storage.sqlite;

/**
 * Probes whether the server classpath provides {@code org.sqlite.JDBC}.
 */
public interface SqliteDriverProbe {

    SqliteDriverProbe DEFAULT = new SqliteDriverProbe() {
        @Override
        public boolean isAvailable() {
            try {
                Class.forName("org.sqlite.JDBC");
                return true;
            } catch (ClassNotFoundException | LinkageError e) {
                return false;
            }
        }
    };

    boolean isAvailable();
}
