package pl.barbershopproject.barbershop.appointment;

import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.flywaydb.core.internal.parser.ParsingContext;
import org.flywaydb.core.internal.resource.StringResource;
import org.flywaydb.database.mysql.MySQLParser;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/**
 * Prepares recognized DEV fixtures before V16, which precedes repeatable migrations.
 * Reuses R__sample_data.sql and Flyway's pinned MySQL parser, including DELIMITER support.
 * Production never registers this callback. No fixtures are created on an empty database here.
 */
@Component
@Profile("dev")
public class DevAppointmentMigrationCallback implements Callback {
    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_EACH_MIGRATE && context.getMigrationInfo() != null
                && context.getMigrationInfo().getVersion() != null
                && "16".equals(context.getMigrationInfo().getVersion().getVersion());
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return false;
    }

    @Override
    public void handle(Event event, Context context) {
        try (var statement = context.getConnection().createStatement()) {
            try (var result = statement.executeQuery("SELECT COUNT(*) FROM flyway_schema_history "
                    + "WHERE script = 'R__sample_data.sql' AND success = 1")) {
                result.next();
                if (result.getInt(1) == 0) {
                    return;
                }
            }
            String sql = new ClassPathResource("db/dev-migration/R__sample_data.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            var parser = new MySQLParser(context.getConfiguration(), new ParsingContext());
            try (var statements = parser.parse(new StringResource(sql))) {
                while (statements.hasNext()) {
                    statement.execute(statements.next().getSql());
                }
            }
        } catch (IOException | SQLException failure) {
            throw new FlywayException("Cannot prepare DEV appointments before V16", failure);
        }
    }

    @Override
    public String getCallbackName() {
        return "prepare-dev-appointment-ranges";
    }
}
