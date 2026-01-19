package app.syedtalha.codebaseanalysis.batch;

import app.syedtalha.codebaseanalysis.model.ClassReport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class ClassReportRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public ClassReportRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void save(long jobExecutionId, String filePath, ClassReport report) {
        try {
            String json = objectMapper.writeValueAsString(report);
            String sql = "MERGE INTO CLASS_REPORTS (JOB_EXECUTION_ID, FILE_PATH, REPORT_JSON) KEY (JOB_EXECUTION_ID, FILE_PATH) VALUES (?, ?, ?)";
            jdbcTemplate.update(sql, jobExecutionId, filePath, json);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize ClassReport", e);
        }
    }

    public boolean exists(long jobExecutionId, String filePath) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM CLASS_REPORTS WHERE JOB_EXECUTION_ID = ? AND FILE_PATH = ?",
                Integer.class,
                jobExecutionId,
                filePath
        );
        return count != null && count > 0;
    }

    public List<ClassReport> findAllByJobExecutionId(long jobExecutionId) {
        return jdbcTemplate.query(
                "SELECT REPORT_JSON FROM CLASS_REPORTS WHERE JOB_EXECUTION_ID = ? ORDER BY FILE_PATH",
                (rs, rowNum) -> {
                    try {
                        return objectMapper.readValue(rs.getString("REPORT_JSON"), ClassReport.class);
                    } catch (JsonProcessingException e) {
                        throw new RuntimeException("Failed to deserialize ClassReport", e);
                    }
                },
                jobExecutionId
        );
    }

    public int countByJobExecutionId(long jobExecutionId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM CLASS_REPORTS WHERE JOB_EXECUTION_ID = ?",
                Integer.class,
                jobExecutionId
        );
        return count != null ? count : 0;
    }
}
