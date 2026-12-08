package hu.bme.pacman.game;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import hu.bme.enums.CellType;
import hu.bme.enums.Directions;
import hu.bme.enums.GhostPersonality;
import hu.bme.enums.GhostState;

/**
 * The rules, with no window and no drawing.
 * One update() is one tick: read the buffered key, step one tile if it is open,
 * then pick up a dot if Pac-Man is standing on one.
 */
public class GameEngine implements Serializable {

    public static final int DOT_SCORE = 10;
    public static final int GHOST_SCORE = 200;
    public static final int POWERPELLET_SCORE = 50;
    public static final int TICKS_PER_SECOND = 60; // 60 frames per second
    public static final int TICKS_PER_STEP = 10; // 60/10 = 6 cells every second
    /** A frightened ghost moves only on every 2nd step, so it is half as fast as Pac-Man. */
    public static final int FRIGHTENED_STEP_INTERVAL = 2;

    /**Number of ghosts eaten by pacman in a single, same FRIGHTENED state */
    private int ghostsEatenInFright = 0;
    /** how many ticks since the last step: [0 - TICKS_PER_STEP -1]*/
    private int tickInStep; 
    /** How many steps the game has taken; frightened ghosts use it to skip steps. */
    private int stepCount;
    /** How many steps the FRIGHTENED state still lasts; 0 means no ghost is frightened by the timer.
     *  A power pellet sets it to frightenedDurationSteps(). */
    private int frightenedStepsLeft;

    private int score;
    private int lives;
    private int currentLevel;
    private final Labyrinth map;
    private final Labyrinth originalMap; // we need this for the level advancements
    private final PacMan pacman;
    private final List<Ghost> ghosts;
    // One shared source of randomness for every ghost. Random is Serializable, so it is saved with the game.
    private final Random random;

    /**
     * A new game on a level from a map file, the map editor, or a test.
     * Always starts fresh: score 0, 3 lives, level 1.
     * A saved game is not loaded through here; loadGameState restores the whole engine.
     */
    public GameEngine(LevelData level) {
        this(level, new Random());
    }

    /**
     * Same as above, but with a given Random. A test can pass new Random(42),
     * and then the ghosts make the same "random" choices on every run.
     */
    public GameEngine(LevelData level, Random random) {
        if (level == null) {
            throw new IllegalArgumentException("No level given");
        }
        if (random == null) {
            throw new IllegalArgumentException("No random source given");
        }

        this.map = level.getMap();
        this.originalMap = this.map.copy();
        this.pacman = level.getPacman();
        // Our own copy: nobody holding the original list can add or remove ghosts behind our back
        this.ghosts = new ArrayList<>(level.getGhosts());
        this.random = random;
        this.score = 0;
        this.lives = 3;
        this.currentLevel = 1;
        this.tickInStep = 0;
    }

    /** Calculates exactly 1 tick of change*/
    public void update() {
        tickInStep++;

        if(tickInStep >= TICKS_PER_STEP) { 
            tickInStep = 0;
            step();
        }
    }

    /** Movement of 1 cell*/
    public void step() {
        if(isGameOver()) { return;}

        // If ghosts are in a frightened state, lower the steps left, if it is zero, they go back to chase
        if(frightenedStepsLeft > 0) {
            frightenedStepsLeft--;
            if(frightenedStepsLeft == 0) {
                for(Ghost ghost : ghosts) {
                    ghost.calmDown();
                }
            }
        }

        stepCount++;
        pacman.processInput();
        stepIfOpen(pacman);
        for (Ghost ghost : ghosts) {
            // A frightened ghost sits out every other step, so it moves at half speed.
            // It still has to remember its position: otherwise prev would point to an old tile,
            // the panel would replay the last slide, and the swap check would compare stale tiles.
            if (ghost.getState() == GhostState.FRIGHTENED && stepCount % FRIGHTENED_STEP_INTERVAL != 0) {
                ghost.rememberPosition();
                continue;
            }
            switch (ghost.getState()) {
                // The eyes head straight home to the ghost's start tile in the Ghost House
                case DEAD -> ghost.chooseDirectionTowards(map, ghost.getStartX(), ghost.getStartY());
                // A frightened ghost flees randomly
                case FRIGHTENED -> ghost.chooseDirection(map, random);
                // CHASE (the only other state that is ever set): the personality's strategy picks the target
                default -> ghost.chooseChaseDirection(map, pacman, random);
            }
            stepIfOpen(ghost);

            // After the step: a DEAD ghost that has just reached home becomes CHASE again
            ghost.respawn();
        }
        checkCollisions();

        if (!map.hasDotsLeft()) {
            nextLevel();
        }
    }

    /**
     * Whether Pac-Man and this ghost met during the last step.
     * Only detects; what happens next (losing a life, eating the ghost) is the caller's job.
     * Call it after everyone has moved, so prev and current position describe the same step.
     */
    private boolean collidesWith(Ghost ghost) {
        // They end the step on the same tile
        if (sameTile(pacman.getX(), pacman.getY(), ghost.getX(), ghost.getY())) {
            return true;
        }
        // They swapped tiles: each now stands where the other stood before, so they passed through each other.
        // Both halves are needed; one alone is also true when Pac-Man simply follows the ghost.
        if(sameTile(pacman.getX(), pacman.getY(), ghost.getPrevX(), ghost.getPrevY()) && sameTile(ghost.getX(), ghost.getY(), pacman.getPrevX(), pacman.getPrevY())){
            return true;
        }

        return false;
    }

    /**
     * How long the FRIGHTENED state lasts on the current level, in steps (one step = one tile of movement).
     * level 1-3: 6 s, level 4-6: 4 s, level 7-10: 2 s, level 11+: 1 s.
     * The table is in seconds because that is how the rules are written; the result is converted
     * to steps with TICKS_PER_SECOND and TICKS_PER_STEP (1 s = 60 / 10 = 6 steps, so 6 s = 36 steps).
     */
    private int frightenedDurationSteps() {
        if (currentLevel <= 0) {
            throw new IllegalStateException("Level can not be negative or zero: " + currentLevel);
        }
        int seconds;
        if (currentLevel <= 3) {
            seconds = 6;
        } else if (currentLevel <= 6) {
            seconds = 4;
        } else if (currentLevel <= 10) {
            seconds = 2;
        } else {
            seconds = 1;
        }
        return seconds * TICKS_PER_SECOND / TICKS_PER_STEP;
    }

    /** A tile is the same only if both the column and the row match. */
    private static boolean sameTile(int x1, int y1, int x2, int y2) {
        return x1 == x2 && y1 == y2;
    }

    public void checkCollisions() {

        // When Pacman goes through a dot
        if (map.getCell(pacman.getX(), pacman.getY()) == CellType.DOT) {
            score += DOT_SCORE;
            map.setCell(pacman.getX(), pacman.getY(), CellType.EMPTY);
        }

        // When Pacman goes through a power pellet (orb)
        if (map.getCell(pacman.getX(), pacman.getY()) == CellType.POWERPELLET) {
            score += POWERPELLET_SCORE;
            for(Ghost ghost : ghosts) {
                ghost.frighten();
            }
            map.setCell(pacman.getX(), pacman.getY(), CellType.EMPTY);
            frightenedStepsLeft = frightenedDurationSteps();
            // A new pellet starts a new series: the next eaten ghost is worth 200 again
            ghostsEatenInFright = 0;
        }

        // Two passes, so the result does not depend on the order of the ghosts in the list:
        // first Pac-Man eats every frightened ghost he met (no break: he can eat two in one step) ...
        for (Ghost ghost : ghosts) {
            if (collidesWith(ghost) && ghost.getState() == GhostState.FRIGHTENED) {
                eatGhost(ghost);
            }
        }
        // ... then any other ghost he met kills him. DEAD ghosts are harmless.
        // Ghosts eaten above are DEAD by now, so they are skipped here too.
        for (Ghost ghost : ghosts) {
            if (collidesWith(ghost) && ghost.getState() != GhostState.DEAD) {
                loseLife();
                break; // at most one life per step
            }
        }
    }

    /**
     * Pair of loseLife(): Pac-Man ate a frightened ghost.
     * Within one fright the ghosts are worth 200, 400, 800, 1600 points (200 * 2^n,
     * where n is how many ghosts were already eaten since the last pellet), never more than 1600.
     */
    private void eatGhost(Ghost ghost) {
        ghost.eaten();
        // 1 << n shifts the 1 bit left n times, giving 2^n (1, 2, 4, 8).
        // Math.min keeps n at most 3, so on a custom map with more ghosts the 5th one is still 1600.
        int doublings = Math.min(ghostsEatenInFright, 3);
        score += GHOST_SCORE * (1 << doublings);
        ghostsEatenInFright++;
    }

    /**What happens after you collide with a ghost */
    private void loseLife() {
        lives--;
        pacman.resetToStart();

        for(Ghost ghost : ghosts) {
            ghost.resetToStart();
        }

        // After you die, every ghost goes out of FRIGhtENED
        frightenedStepsLeft = 0;

    }
    /**
     * Logic if advancing to the next level
    */
    public void nextLevel() {
        this.currentLevel++;

        for (int x = 0; x < map.getWidth(); x++) {
            for (int y = 0; y < map.getHeight(); y++) {
                map.setCell(x, y, originalMap.getCell(x, y));
            }
        }

        // reset characters to their original position
        pacman.resetToStart();
        for (Ghost g : ghosts) {
            g.resetToStart();
        }

        // new level, so new base state
        frightenedStepsLeft = 0;
        ghostsEatenInFright = 0;
    }

    public boolean isGameOver() {
        if(lives <= 0) return true;
        else return false;
    }

    /**Return double between 0.0 and 1.0 (progress of step) */
    public double getStepProgress() {
        double currentStepProgress = ((double)tickInStep / TICKS_PER_STEP); 
        return currentStepProgress;
    }

    /**
     * Writes this whole GameEngine, as-is, to a binary file (ObjectOutputStream).
     * PacMan.currentCommand is transient, so a buffered keystroke is never part of the file.
     */
    public void saveGameState(String file) throws IOException {
        if (file == null || file.isBlank()) {
            throw new IllegalArgumentException("No save file given");
        }

        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(file))) {
            out.writeObject(this);
        }
    }
    
    
    private void stepIfOpen(GameObject entity) {
        entity.rememberPosition();
        if (entity.getDirection() == Directions.IDLE) {
            return;
        }
        int nextX = nextColumn(entity);
        int nextY = nextRow(entity);
        if (map.isWalkable(nextX, nextY)) {
            entity.move();
        }
    }

    

    private int nextColumn(GameObject entity) {
        int step = entity.getSpeed();
        return switch (entity.getDirection()) {
            case LEFT -> entity.getX() - step;
            case RIGHT -> entity.getX() + step;
            default -> entity.getX();
        };
    }

    private int nextRow(GameObject entity) {
        int step = entity.getSpeed();
        return switch (entity.getDirection()) {
            case UP -> entity.getY() - step;
            case DOWN -> entity.getY() + step;
            default -> entity.getY();
        };
    }

    
    /**
     * Factory: deserialises a whole GameEngine from a file written by saveGameState.
     * Returns a brand new instance rather than mutating an existing one, because most of
     * GameEngine's fields (map, pacman, ghosts, random, ...) are final and cannot be
     * reassigned after construction - the same reason LevelManager.loadFromCSV also
     * returns a new LevelData instead of filling in an existing one.
     *
     * @param file path of the save file
     * @return the GameEngine exactly as it was when saveGameState wrote it
     * @throws IOException if the file is missing, cannot be read, or is not a saved game
     * @throws ClassNotFoundException if the JVM cannot resolve a class found in the stream
     * @throws IllegalArgumentException if no file name is given
     */
    public static GameEngine loadGameState(String file) throws IOException, ClassNotFoundException {
        if (file == null || file.isBlank()) {
            throw new IllegalArgumentException("No save file given");
        }

        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(file))) {
            Object loaded = in.readObject();
            // The player can pick any file now. A serialized object of another class would make a
            // plain cast throw ClassCastException (a RuntimeException the caller does not expect),
            // so it is reported as an IOException instead, like every other "bad file" case.
            if (!(loaded instanceof GameEngine engine)) {
                throw new IOException("Not a Pac-Man save file: " + file);
            }
            return engine;
        }
    }


    public int getScore() {
        return score;
    }

    public int getLives() {
        return lives;
    }

    public int getCurrentLevel() {
        return currentLevel;
    }

    public Labyrinth getMap() {
        return map;
    }

    public PacMan getPacman() {
        return pacman;
    }

    public List<Ghost> getGhosts() {
        return ghosts;
    }

}