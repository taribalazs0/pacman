package hu.bme.pacman.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import hu.bme.enums.CellType;
import hu.bme.enums.GhostPersonality;
import hu.bme.pacman.game.LevelData;

class LevelManagerTest {

    /** JUnit creates a fresh, empty folder for every test and deletes it afterwards. */
    @TempDir
    Path tempDir;

    private Path missingFile;
    private Path badSymbolFile;

    @BeforeEach
    void setUp() throws IOException {
        missingFile = tempDir.resolve("missing.txt");
        badSymbolFile = tempDir.resolve("bad.txt");
        // 'X' is not a map symbol
        Files.writeString(badSymbolFile, "#####\n#P.X#\n#####\n");
    }

    @Test
    void loadingAMissingMapFileThrowsIOException() {
        // Act + Assert: the lambda is only run inside assertThrows
        assertThrows(IOException.class, () -> LevelManager.loadFromCSV(missingFile.toString()));
    }

    @Test
    void anUnknownSymbolInTheMapIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> LevelManager.loadFromCSV(badSymbolFile.toString()));
    }

    @Test
    void aMapFileLoadsCorrectlyAndSavesBackUnchanged() throws IOException {
        // Arrange: a small valid map with every kind of tile, Pac-Man and one ghost
        Path original = tempDir.resolve("map.txt");
        Path copy = tempDir.resolve("copy.txt");
        Files.write(original, List.of("#######", "#P.o_T#", "#######"));

        // Act: load it, then write the loaded level out again
        LevelData level = LevelManager.loadFromCSV(original.toString());
        LevelManager.saveToCSV(copy.toString(), level);

        // Assert: the symbols became the right objects ...
        assertEquals(1, level.getPacman().getX());
        assertEquals(1, level.getPacman().getY());
        assertEquals(1, level.getGhosts().size());
        assertEquals(GhostPersonality.TRACKER, level.getGhosts().get(0).getPersonality());
        assertEquals(5, level.getGhosts().get(0).getX());
        assertEquals(CellType.DOT, level.getMap().getCell(2, 1));
        assertEquals(CellType.POWERPELLET, level.getMap().getCell(3, 1));
        assertEquals(CellType.EMPTY, level.getMap().getCell(5, 1), "a ghost stands on an EMPTY tile");
        // ... and saving writes back exactly the same picture
        assertEquals(Files.readAllLines(original), Files.readAllLines(copy));
    }
}
