package app.syedtalha.codebaseanalysis.batch;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class JobMetadataRepository {

    private final JdbcTemplate jdbcTemplate;

    public JobMetadataRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void saveTotalFiles(long jobExecutionId, int totalFiles) {
        String sql = "MERGE INTO JOB_METADATA (JOB_EXECUTION_ID, TOTAL_FILES) KEY (JOB_EXECUTION_ID) VALUES (?, ?)";
        jdbcTemplate.update(sql, jobExecutionId, totalFiles);
    }

    public Optional<Integer> getTotalFiles(long jobExecutionId) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT TOTAL_FILES FROM JOB_METADATA WHERE JOB_EXECUTION_ID = ?",
                    Integer.class,
                    jobExecutionId
            );
            return Optional.ofNullable(count);
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
