package io.gluonify.source;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;

import io.gluonify.source.notes.FileNoteStore;
import io.gluonify.source.notes.NoteStore;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.restassured.http.ContentType;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The notes REST API: permissions (token roles), validation, full lifecycle. In-memory storage (default). */
@QuarkusTest
class NotesResourceTest {
    @Test
    void sansJetonL_apiEstFermee() {
        given().when().get("/api/notes").then().statusCode(401);
        given().contentType(ContentType.JSON).body("{\"title\":\"x\"}").when().post("/api/notes").then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "ada", roles = {"source:read", "source:write"})
    void cycleDeVieComplet() {
        String location = given().contentType(ContentType.JSON).body("{\"title\":\"Courses\",\"body\":\"du pain\"}")
                .when().post("/api/notes").then().statusCode(201)
                .body("title", is("Courses")).body("author", is("ada")).body("id", notNullValue()).body("createdAt", notNullValue())
                .extract().header("Location");
        String id = location.substring(location.lastIndexOf('/') + 1);
        given().when().get("/api/notes").then().statusCode(200).body("id", hasItem(id));
        given().when().get(location).then().statusCode(200).body("body", is("du pain"));
        given().when().delete(location).then().statusCode(204);
        given().when().get(location).then().statusCode(404);
        given().when().delete("/api/notes/" + id).then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "ada", roles = {"source:read", "source:write"})
    void laValidationRefuseUnCorpsInvalide() {
        given().contentType(ContentType.JSON).body("{\"title\":\"\"}").when().post("/api/notes").then().statusCode(400);
        given().contentType(ContentType.JSON).body("{\"body\":\"sans titre\"}").when().post("/api/notes").then().statusCode(400);
        given().contentType(ContentType.JSON).body("{\"title\":\"" + "x".repeat(121) + "\"}").when().post("/api/notes").then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "lecteur", roles = {"source:read"})
    void unLecteurNePeutPasEcrire() {
        given().when().get("/api/notes").then().statusCode(200);
        given().contentType(ContentType.JSON).body("{\"title\":\"x\"}").when().post("/api/notes").then().statusCode(403);
        given().when().delete("/api/notes/quelconque").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "autre", roles = {"quelque:chose"})
    void unJetonSansLeBonRoleEstRefuse() {
        given().when().get("/api/notes").then().statusCode(403);
    }

    @Test
    @TestSecurity(user = "ada", roles = {"source:read", "source:write"})
    void leContratOpenApiDecritLApi() {
        given().when().get("/q/openapi?format=json").then().statusCode(200).body(containsString("/api/notes")).body(containsString("/hooks/events")).body(containsString("Notes"));
        given().when().get("/q/swagger-ui/").then().statusCode(200);
    }

    @Test
    @TestSecurity(user = "ada", roles = {"source:read"})
    void aStorageThatDoesNotAnswerIsAnErrorNotAnUnknownNote(@TempDir final Path dir) throws Exception {
        final String id = "1234567890123-00000000-0000-0000-0000-000000000000";
        QuarkusMock.installMockForType(new FileNoteStore(dir), NoteStore.class); // for this test only
        given().when().get("/api/notes/" + id).then().statusCode(404);
        Files.createDirectory(dir.resolve(id + ".json")); // an entry whose reading fails
        given().when().get("/api/notes/" + id).then().statusCode(500);
        given().when().get("/api/notes").then().statusCode(500);
    }

    @Test
    void santeEtMesuresSontOuvertes() {
        given().when().get("/q/health/ready").then().statusCode(200).body(containsString("notes storage")).body(containsString("memory"));
        given().when().get("/q/health/live").then().statusCode(200);
        given().when().get("/q/metrics").then().statusCode(200).body(containsString("jvm_memory"));
        given().when().get("/q/health").then().statusCode(200).header("Content-Type", containsString("json")).body(endsWith("}"));
    }
}
