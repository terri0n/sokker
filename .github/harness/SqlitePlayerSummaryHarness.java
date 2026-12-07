import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;

public final class SqlitePlayerSummaryHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sokker-player-summary-");
        try {
            SqliteDatabase database = new SqliteDatabase(root.resolve("asistente.db").toFile());
            database.initialize();
            TeamPlayerDAO dao = new TeamPlayerDAO(database);
            StringBuilder serialized = new StringBuilder();
            for (int i = 0; i < 140; i++) {
                if (i > 0) serialized.append(',');
                serialized.append("field").append(i);
            }
            Map<Integer, String> records = new LinkedHashMap<Integer, String>();
            records.put(123, serialized.toString());
            dao.save(456, "PLAYER", 0, records);

            Map<Integer, String> summary = dao.loadSummary(456, "PLAYER", 0);
            require(summary.size() == 1, "Summary did not return the player");
            String[] fields = summary.get(123).split(",", -1);
            require(fields.length == 78, "Summary should be capped at 78 fields, got " + fields.length);
            require("field0".equals(fields[0]) && "field77".equals(fields[77]),
                    "Summary did not preserve the serialized field prefix");

            Map<Integer, String> complete = dao.load(456, "PLAYER", 0);
            require(serialized.toString().equals(complete.get(123)),
                    "Summary read modified or truncated the stored player record");
            System.out.println("SqlitePlayerSummaryHarness: OK");
        } finally {
            // The temporary database is isolated and removed with the runner workspace.
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
