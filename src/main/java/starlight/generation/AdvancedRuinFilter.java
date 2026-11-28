package starlight.generation;
import starlight.ui.ModFilterOptions;
import arc.Core;
import arc.struct.IntSeq;
import arc.util.noise.Simplex;
import mindustry.content.Blocks;
import mindustry.gen.Iconc;
import mindustry.maps.filters.FilterOption;
import mindustry.maps.filters.GenerateFilter;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.environment.OreBlock;
import java.util.ArrayList;
import java.util.List;
import static mindustry.maps.filters.FilterOption.oresFloorsOptional;
import static mindustry.maps.filters.FilterOption.floorsOptional;
import static mindustry.maps.filters.FilterOption.wallsOptional;
public class AdvancedRuinFilter extends GenerateFilter {
    public Block replaceOverlay = Blocks.metalTiles1;
    public CenterMode centerMode = CenterMode.overlay;
    public GenerationMode generationMode = GenerationMode.scatter;
    public StructurePreset structurePreset = StructurePreset.large;
    public Block structureFloor = Blocks.metalFloor;
    public Block structureMainFloor = Blocks.metalTiles1;
    public Block structureWall = Blocks.metalWall2;
    public Block structureAccentWall = Blocks.metalWall1;
    public Block structureDamageFloor = Blocks.metalFloorDamaged;
    public float autoDensity = 25f;
    public float minCenterSpacing = 24f;
    public RuinStep[] steps = RuinStep.defaults();
    public float scl = 40f, threshold = 0.5f, octaves = 3f, falloff = 0.5f, tilt = 0f;
    public float distortScl = 10f, distortMag = 5f;
    private transient IntSeq centers;
    private transient CenterIndex centerIndex;
    private transient TileState[] computed;
    private transient boolean[] floorModified;
    private transient boolean[] blockModified;
    private transient boolean mapComputed;
    private transient int tilesLeft;
    private transient int computedWidth;
    private transient int computedHeight;
    private transient GenerateInput computedInput;
    @Override
    public String name() {
        return Core.bundle.get("filter.advancedruin.name", "Продвинутые руины");
    }
    @Override
    public FilterOption[] options() {
        ensureDefaults();
        ArrayList<FilterOption> options = new ArrayList<>();
        options.add(new ModFilterOptions.BlockOption("replace", () -> replaceOverlay,
            block -> replaceOverlay = block, oresFloorsOptional));
        options.add(new RuinFilterOptions.CenterModeOption(this));
        options.add(new ModFilterOptions.SliderOption("auto-density", () -> autoDensity,
            value -> autoDensity = value, 0f, 100f, 1f));
        options.add(new ModFilterOptions.SliderOption("min-center-spacing", () -> minCenterSpacing,
            value -> minCenterSpacing = value, 0f, 256f, 1f));
        options.add(new RuinFilterOptions.GenerationModeOption(this));
        if (generationMode == GenerationMode.structured) {
            options.add(new RuinFilterOptions.StructurePresetOption(this));
            options.add(new ModFilterOptions.BlockOption("structure-floor", () -> structureFloor,
                block -> structureFloor = block, floorsOptional));
            options.add(new ModFilterOptions.BlockOption("structure-main-floor", () -> structureMainFloor,
                block -> structureMainFloor = block, floorsOptional));
            options.add(new ModFilterOptions.BlockOption("structure-wall", () -> structureWall,
                block -> structureWall = block,
                block -> block == Blocks.air || wallsOptional.get(block) && block.isStatic()));
            options.add(new ModFilterOptions.BlockOption("structure-accent-wall", () -> structureAccentWall,
                block -> structureAccentWall = block,
                block -> block == Blocks.air || wallsOptional.get(block) && block.isStatic()));
            options.add(new ModFilterOptions.BlockOption("structure-damage-floor", () -> structureDamageFloor,
                block -> structureDamageFloor = block, floorsOptional));
        } else {
            options.add(new RuinFilterOptions.StepsEditOption(this));
        }
        options.add(new ModFilterOptions.SliderOption("scale", () -> scl, value -> scl = value, 1f, 500f, 1f));
        options.add(new ModFilterOptions.SliderOption("threshold", () -> threshold, value -> threshold = value, 0f, 1f, 0.01f));
        options.add(new ModFilterOptions.SliderOption("octaves", () -> octaves, value -> octaves = value, 1f, 10f, 1f));
        options.add(new ModFilterOptions.SliderOption("falloff", () -> falloff, value -> falloff = value, 0f, 1f, 0.01f));
        options.add(new ModFilterOptions.SliderOption("tilt", () -> tilt, value -> tilt = value, -4f, 4f, 0.01f));
        options.add(new ModFilterOptions.SliderOption("distort-scale", () -> distortScl,
            value -> distortScl = value, 1f, 20f, 0.1f));
        options.add(new ModFilterOptions.SliderOption("distort-mag", () -> distortMag,
            value -> distortMag = value, 0f, 10f, 0.1f));
        return options.toArray(new FilterOption[0]);
    }
    @Override
    public char icon() {
        return Iconc.blockStoneWall;
    }
    @Override
    public void apply(GenerateInput input) {
        if (input == null || input.width <= 0 || input.height <= 0) return;
        int size = input.width * input.height;
        if (mapComputed && computedInput != input) resetComputedMap();
        if (mapComputed && input.x == 0 && input.y == 0 && tilesLeft < size) {
            resetComputedMap();
        }
        if (!mapComputed || computedWidth != input.width || computedHeight != input.height) {
            ensureDefaults();
            computedWidth = input.width;
            computedHeight = input.height;
            computedInput = input;
            rebuildCenters(input);
            computeMap(input);
            mapComputed = true;
            tilesLeft = size;
        }
        writeTile(input);
        if (--tilesLeft <= 0) resetComputedMap();
    }
    public int centerCount() {
        return centers == null ? 0 : centers.size;
    }
    private void computeMap(GenerateInput input) {
        int width = input.width;
        int height = input.height;
        int size = width * height;
        computed = new TileState[size];
        floorModified = new boolean[size];
        blockModified = new boolean[size];
        for (int index = 0; index < size; index++) {
            int x = index % width;
            int y = index / width;
            computed[index] = readState(input, x, y);
        }
        TileState[] baseline = copyStates(computed);
        boolean structured = usesStructuredMode(width, height);
        if (structured) {
            computeStructured(baseline, width, height);
        } else if (steps != null && steps.length > 0 && centers != null && centers.size > 0) {
            float maxRadius = maxStepRadius();
            centerIndex = new CenterIndex(width, height, maxRadius);
            for (int i = 0; i < centers.size; i++) {
                int center = centers.get(i);
                centerIndex.add(center % width, center / width);
            }
            for (RuinStep step : steps) {
                if (step == null) continue;
                for (int x = 0; x < width; x++) {
                    for (int y = 0; y < height; y++) {
                        if (!passesNoise(x, y)) continue;
                        int index = x + y * width;
                        if (centerIndex == null || !centerIndex.hasMatch(x, y, step)) continue;
                        if (centerMode == CenterMode.auto && !isAutoProcessable(baseline[index])) continue;
                        applyStep(computed[index], baseline[index], step, index);
                    }
                }
            }
        }
        if (!structured) applyDistort(computed, baseline, width, height);
    }
    private void computeStructured(TileState[] baseline, int width, int height) {
        int size = width * height;
        StructuredRuinLayout.Spec structureSpec = StructuredRuinLayout.spec(width, height, structurePreset);
        Block[] generatedFloors = new Block[size];
        Block[] generatedWalls = new Block[size];
        boolean[] generatedFloor = new boolean[size];
        boolean[] generatedWall = new boolean[size];
        boolean[] criticalFloor = new boolean[size];
        boolean[] criticalWall = new boolean[size];
        Block staticWall = structureWallBlock();
        Block accentWall = structureAccentWallBlock();
        Block debrisWall = structureDebrisWallBlock();
        for (int centerIndex = 0; centerIndex < centers.size; centerIndex++) {
            int packed = centers.get(centerIndex);
            int centerX = packed % width;
            int centerY = packed / width;
            StructuredRuinLayout.Layout layout = StructuredRuinLayout.generate(
                width, height, centerX, centerY, seed, structurePreset);
            for (int localY = 0; localY < layout.span; localY++) {
                for (int localX = 0; localX < layout.span; localX++) {
                    int local = localX + localY * layout.span;
                    int x = layout.originX + localX;
                    int y = layout.originY + localY;
                    if (x < 0 || y < 0 || x >= width || y >= height) continue;
                    int index = x + y * width;
                    if (centerMode == CenterMode.auto && !isAutoProcessable(baseline[index])) continue;
                    if (layout.floor[local]) {
                        boolean protectedFloor = layout.criticalFloor[local];
                        Block floor;
                        if (layout.mainFloor[local]) {
                            floor = structureMainFloor;
                        } else if (layout.panelFloor[local]) {
                            floor = structurePanelFloor(x, y, centerX, centerY);
                        } else {
                            floor = structureFloor;
                        }
                        if (!(floor instanceof Floor)) floor = structureFloor;
                        if (!protectedFloor && structuredDamage(x, y, centerX, centerY,
                            structureSpec.floorDamage, 0x31)) {
                            floor = structureDamageFloorVariant(x, y, centerX, centerY);
                        }
                        if (floor instanceof Floor) {
                            if (!generatedFloor[index] || protectedFloor || !criticalFloor[index]) {
                                generatedFloors[index] = floor;
                                criticalFloor[index] = protectedFloor;
                            }
                            generatedFloor[index] = true;
                            generatedWall[index] = false;
                            generatedWalls[index] = null;
                        }
                    } else if ((layout.wall[local] || layout.debrisWall[local])
                        && !generatedFloor[index]) {
                        boolean protectedWall = layout.criticalWall[local];
                        Block wall = layout.mainWall[local] ? staticWall
                            : layout.debrisWall[local] ? debrisWall : accentWall;
                        if (!protectedWall && structuredDamage(x, y, centerX, centerY,
                            structureSpec.wallDamage, 0x57)) {
                            wall = Blocks.air;
                        }
                        if (wall != null) {
                            if (!generatedWall[index] || protectedWall || !criticalWall[index]) {
                                generatedWalls[index] = wall;
                                criticalWall[index] = protectedWall;
                            }
                            generatedWall[index] = true;
                        }
                    }
                }
            }
        }
        for (int index = 0; index < size; index++) {
            if (generatedFloor[index]) {
                TileState state = computed[index];
                state.floor = (Floor)generatedFloors[index];
                floorModified[index] = true;
            }
            if (generatedWall[index] && !generatedFloor[index]) {
                computed[index].block = generatedWalls[index];
                blockModified[index] = true;
            }
        }
    }
    private boolean structuredDamage(int x, int y, int centerX, int centerY, float chance, int salt) {
        if (chance <= 0f) return false;
        float scale = finiteAtLeast(distortScl, 1f);
        float magnitude = finiteAtLeast(distortMag, 0f);
        float warpedX = x + distortionNoise(salt, x, y, scale, magnitude / 2f);
        float warpedY = y + distortionNoise(salt + 1, x, y, scale, magnitude / 2f);
        return passesNoise(warpedX, warpedY)
            && random01(seed ^ salt ^ centerX * 0x632be59b ^ centerY * 0x85157af5, x, y) < chance;
    }
    private Block structureWallBlock() {
        return structureWall == Blocks.air || structureWall.isStatic() ? structureWall : Blocks.metalWall2;
    }
    private Block structureAccentWallBlock() {
        return structureAccentWall == Blocks.air || structureAccentWall.isStatic()
            ? structureAccentWall : Blocks.metalWall1;
    }
    private Block structureDebrisWallBlock() {
        if (structureWall == Blocks.metalWall3) return structureWall;
        if (structureAccentWall == Blocks.metalWall3) return structureAccentWall;
        return Blocks.metalWall3;
    }
    private Block structurePanelFloor(int x, int y, int centerX, int centerY) {
        int value = seed ^ x * 0x9e3779b9 ^ y * 0x85ebca6b
            ^ centerX * 0xc2b2ae35 ^ centerY * 0x27d4eb2d;
        value ^= value >>> 16;
        return switch (value & 3) {
            case 0 -> Blocks.metalTiles2;
            case 1 -> Blocks.metalTiles3;
            case 2 -> Blocks.metalTiles4;
            default -> Blocks.metalTiles2;
        };
    }
    private Block structureDamageFloorVariant(int x, int y, int centerX, int centerY) {
        int value = seed ^ x * 0x632be59b ^ y * 0x85157af5
            ^ centerX * 0xc2b2ae35 ^ centerY * 0x27d4eb2d;
        value ^= value >>> 16;
        return switch (value & 15) {
            case 0, 1, 2, 3, 4, 12, 13, 14, 15 -> structureDamageFloor;
            case 5 -> Blocks.metalFloorDamaged;
            case 6 -> Blocks.metalFloor2;
            case 7 -> Blocks.metalFloor3;
            case 8 -> Blocks.metalFloor4;
            case 9 -> Blocks.metalFloor5;
            case 10 -> Blocks.metalTiles8;
            default -> Blocks.metalTiles11;
        };
    }
    private void applyDistort(TileState[] state, TileState[] baseline, int width, int height) {
        float scale = finiteAtLeast(distortScl, 1f);
        float magnitude = finiteAtLeast(distortMag, 0f);
        if (magnitude <= 0f) return;
        int size = width * height;
        TileState[] source = copyStates(state);
        TileState[] destination = copyStates(baseline);
        boolean[] newFloorModified = new boolean[size];
        boolean[] newBlockModified = new boolean[size];
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int index = x + y * width;
                if (!floorModified[index] && !blockModified[index]) continue;
                int outputX = sampleCoordinate(x, distortionNoise(0, x, y, scale, magnitude / 2f), width);
                int outputY = sampleCoordinate(y, distortionNoise(1, x, y, scale, magnitude / 2f), height);
                int destinationIndex = outputX + outputY * width;
                if (floorModified[index]) {
                    destination[destinationIndex].floor = source[index].floor;
                    newFloorModified[destinationIndex] = true;
                }
                if (blockModified[index]) {
                    destination[destinationIndex].block = source[index].block;
                    newBlockModified[destinationIndex] = true;
                }
            }
        }
        System.arraycopy(destination, 0, state, 0, size);
        floorModified = newFloorModified;
        blockModified = newBlockModified;
    }
    private void writeTile(GenerateInput input) {
        int x = clampCoordinate(input.x, input.width);
        int y = clampCoordinate(input.y, input.height);
        int index = x + y * input.width;
        if (computed == null || (!floorModified[index] && !blockModified[index])) return;
        TileState state = computed[index];
        if (floorModified[index] && state.floor != null) {
            Floor floor = state.floor;
            input.floor = floor;
            Block overlay = input.overlay == null ? Blocks.air : input.overlay;
            if (!floor.hasSurface() && overlay instanceof OreBlock
                && overlay instanceof Floor overlayFloor && overlayFloor.needsSurface) {
                input.overlay = Blocks.air;
            }
        }
        if (!blockModified[index]) return;
        Block currentBlock = input.block == null ? Blocks.air : input.block;
        if (currentBlock.synthetic() || currentBlock.isStatic()) return;
        if (state.block == Blocks.air) {
            input.block = Blocks.air;
        } else if (state.block != null && !state.block.synthetic()) {
            input.block = state.block;
        }
    }
    private void rebuildCenters(GenerateInput input) {
        if (centers == null) centers = new IntSeq();
        centers.clear();
        if (centerMode == CenterMode.auto) {
            rebuildAutomaticCenters(input);
            return;
        }
        Block marker = replaceOverlay == null ? Blocks.metalTiles1 : replaceOverlay;
        if (marker == null) return;
        for (int x = 0; x < input.width; x++) {
            for (int y = 0; y < input.height; y++) {
                Tile tile = readTile(input, x, y);
                if (tile != null && tile.overlay() == marker) {
                    centers.add(x + y * input.width);
                } else if (tile == null && x == input.x && y == input.y && input.overlay == marker) {
                    centers.add(x + y * input.width);
                }
            }
        }
    }
    private void rebuildAutomaticCenters(GenerateInput input) {
        float density = clamp(autoDensity, 0f, 100f) / 100f;
        float spacing = finiteAtLeast(minCenterSpacing, 0f);
        boolean structured = usesStructuredMode(input.width, input.height);
        StructuredRuinLayout.Spec structureSpec = structured
            ? StructuredRuinLayout.spec(input.width, input.height, structurePreset) : null;
        float effectiveSpacing = Math.max(spacing, structured ? structureSpec.span : 0f);
        int spacingCells = Math.max(1, (int)Math.ceil(effectiveSpacing));
        CenterIndex selected = new CenterIndex(input.width, input.height, spacingCells);
        StructureIndex occupied = structured ? new StructureIndex(input.width, input.height,
            structureSpec.span) : null;
        int startX = positiveHash(seed, 0x13579bdf, 0) % input.width;
        int startY = positiveHash(seed, 0x2468ace0, 1) % input.height;
        boolean singleLarge = structured && structurePreset == StructurePreset.large;
        outer:
        for (int offsetX = 0; offsetX < input.width; offsetX++) {
            int x = (startX + offsetX) % input.width;
            for (int offsetY = 0; offsetY < input.height; offsetY++) {
                int y = (startY + offsetY) % input.height;
                TileState state = readState(input, x, y);
                if (!isAutoCenterCandidate(state)) continue;
                if (density <= 0f || (density < 1f && random01(seed, x, y) > density)) continue;
                if (effectiveSpacing > 0f && selected.hasNearby(x, y, effectiveSpacing)) continue;
                StructuredRuinLayout.Bounds bounds = null;
                if (structured) {
                    bounds = StructuredRuinLayout.bounds(input.width, input.height, 
            
