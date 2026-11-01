package io.silvicky.item_br.worldgen.abyss;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.material.rule.BlockRule;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * The crater demo: a noise world shaped like one layer of an abyss.
 *
 * <p>The terrain is vanilla noise machinery - a {@link NoiseBasedChunkGenerator} with a
 * {@link NoiseGeneratorSettings} built here, whose {@code final_density} is a {@link CraterDensity}. Nothing is
 * placed block by block; the shape is the density function, and the surface rule is a plain
 * {@link BlockRule} of stone, so there is no bedrock layer and no deepslate anywhere.
 *
 * <h2>The one thing that is not vanilla</h2>
 *
 * <p>The ocean. Vanilla decides fluid by height alone: with a sea level set, <em>every</em> air block below it
 * becomes water, wherever it is. That rule cannot express "ocean outside the rim, dry shaft inside it", because
 * both are below sea level. The aquifer can be told otherwise, but only through noise-driven floodedness, which
 * would leave the shoreline patchy. So the sea level handed to the noise generator is 0 - vanilla places no fluid
 * at all - and {@link #fillOcean} puts the water in afterwards, from the same radius the shape uses. The world is
 * still generated entirely by density functions; the water is the one derived pass on top.
 *
 * <h2>Why the parameters live here and not in a noise-settings file</h2>
 *
 * <p>They are the same numbers the density function needs, and duplicating them across a dimension file and a
 * {@code noise_settings} file is how the two come to disagree. The generator owns them, builds the settings, and
 * hands the same values to both the terrain and the water. The cost is that the settings are a
 * {@code Holder.direct} rather than a datapack entry; they serialise inline, which is exactly what a one-off demo
 * wants.
 */
public class CraterWorldGen extends ChunkGenerator
{
    public static final MapCodec<CraterWorldGen> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    BiomeSource.CODEC.fieldOf("biome_source").forGetter(generator -> generator.biomeSource),
                    Codec.intRange(16, 1 << 20).fieldOf("outer_radius").forGetter(generator -> generator.outerRadius),
                    Codec.intRange(0, 1 << 20).fieldOf("hole_radius").forGetter(generator -> generator.holeRadius),
                    Codec.INT.fieldOf("rim_height").forGetter(generator -> generator.rimHeight),
                    Codec.INT.fieldOf("floor_height").forGetter(generator -> generator.floorHeight),
                    Codec.intRange(1, 1 << 16).fieldOf("cliff_width").forGetter(generator -> generator.cliffWidth),
                    Codec.floatRange(0.001f, 1.0e6f).fieldOf("steepness").forGetter(generator -> generator.steepness),
                    Codec.FLOAT.optionalFieldOf("detail_amplitude", 0.0f)
                            .forGetter(generator -> generator.detailAmplitude),
                    Codec.INT.optionalFieldOf("ocean_level", 512).forGetter(generator -> generator.oceanLevel),
                    Codec.INT.optionalFieldOf("min_y", 0).forGetter(generator -> generator.minY),
                    Codec.INT.optionalFieldOf("height", 1024).forGetter(generator -> generator.height),
                    DensityFunction.CODEC.optionalFieldOf("detail")
                            .forGetter(generator -> Optional.ofNullable(generator.detail))
            ).apply(instance, instance.stable((biomeSource, outerRadius, holeRadius, rimHeight, floorHeight, cliffWidth,
                                               steepness, detailAmplitude, oceanLevel, minY, height, detail) ->
                    new CraterWorldGen(biomeSource, outerRadius, holeRadius, rimHeight, floorHeight, cliffWidth,
                            steepness, detailAmplitude, oceanLevel, minY, height, detail.orElse(null)))));

    private final BiomeSource biomeSource;
    private final int outerRadius;
    private final int holeRadius;
    private final int rimHeight;
    private final int floorHeight;
    private final int cliffWidth;
    private final float steepness;
    private final float detailAmplitude;
    private final int oceanLevel;
    private final int minY;
    private final int height;
    private final @Nullable DensityFunction detail;

    /** The vanilla noise generator that does the actual work; this class only shapes and floods. */
    private final NoiseBasedChunkGenerator terrain;

    public CraterWorldGen(BiomeSource biomeSource,
                          int outerRadius, int holeRadius, int rimHeight, int floorHeight, int cliffWidth,
                          float steepness, float detailAmplitude, int oceanLevel, int minY, int height,
                          @Nullable DensityFunction detail)
    {
        super(biomeSource);
        this.biomeSource = biomeSource;
        this.outerRadius = outerRadius;
        this.holeRadius = holeRadius;
        this.rimHeight = rimHeight;
        this.floorHeight = floorHeight;
        this.cliffWidth = cliffWidth;
        this.steepness = steepness;
        this.detailAmplitude = detailAmplitude;
        this.oceanLevel = oceanLevel;
        this.minY = minY;
        this.height = height;
        this.detail = detail;

        CraterDensity density = new CraterDensity(CraterDensity.Mode.DENSITY, outerRadius, holeRadius, rimHeight,
                floorHeight, cliffWidth, steepness, detailAmplitude, detail);
        CraterDensity surface = new CraterDensity(CraterDensity.Mode.SURFACE, outerRadius, holeRadius, rimHeight,
                floorHeight, cliffWidth, steepness, detailAmplitude, detail);

        //No climate anywhere: the biome source is fixed, so nothing samples temperature or the rest. Constants
        //rather than a copied overworld router, which would also have brought the overworld's absolute heights
        //(-64..320) into a 0..1024 world.
        DensityFunction zero = DensityFunctions.zero();
        NoiseRouter router = new NoiseRouter(zero, zero, zero, zero, zero, zero, surface, density);

        NoiseGeneratorSettings settings = new NoiseGeneratorSettings(
                NoiseSettings.create(minY, height),
                Blocks.STONE.defaultBlockState(),
                Blocks.WATER.defaultBlockState(),
                router,
                //Stone. The soil is laid down by `surfacePass`; see that method for why a vanilla surface rule was
                //not used here.
                Holder.direct(new BlockRule(Blocks.STONE.defaultBlockState())),
                //No preferred spawn point; getOrigin() falls back to the shared one, which is right for a demo
                //that is reached by command rather than by spawning into it.
                List.of(),
                //Sea level 0: vanilla places no fluid at all. See the class note and fillOcean.
                0,
                false,
                //Aquifers off. With them on, the same reason: they would choose floodedness by noise, and the
                //shoreline would be a lottery.
                Optional.empty(),
                false,
                NoiseGeneratorSettings.DebugFunctions.EMPTY);

        this.terrain = new NoiseBasedChunkGenerator(biomeSource, Holder.direct(settings));
    }

    @Override
    protected @NonNull MapCodec<? extends ChunkGenerator> codec()
    {
        return CODEC;
    }

    /**
     * Soil: grass on dry ground, dirt under it, stone below.
     *
     * <p><b>Why this is a pass and not a material rule.</b> There was a vanilla-style rule here -
     * {@code abovePreliminarySurface} around {@code stone_depth} tests around {@code block} results - and it was
     * never wired into the settings, so the world was stone at every height. Wiring it would still have been a
     * gamble: its gate turns on the <em>preliminary surface</em> this generator supplies as a second
     * {@link CraterDensity} in {@code SURFACE} mode, and the machinery samples a whole column volume and takes a
     * minimum of it. What shape that value has to take for the gate to open could not be established from the
     * bytecode, and the failure mode is silent - a false gate simply falls through to the default block.
     *
     * <p>So the soil is decided here, from the same numbers the terrain uses, and it cannot silently no-op: the top
     * solid block of every column is inspected and rewritten. The terrain itself is still entirely the density
     * function's work; this is the same kind of derived pass as the sea.
     *
     * <p>Only {@code STONE} is replaced, so nothing the terrain placed deliberately is disturbed. The top block is
     * found through {@code OCEAN_FLOOR_WG}, which ignores fluids - the water is placed after this, but depending on
     * the order would be a trap worth avoiding.
     *
     * <p>“Dry or seabed” is decided by distance from the origin, using the same shoreline radius as
     * {@link #fillOcean}, so the two cannot disagree about where the land ends.
     */
    private void surfacePass(ChunkAccess chunk)
    {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        ChunkPos pos = chunk.getPos();
        double dryRadius = outerRadius - cliffWidth;
        double limit = dryRadius * dryRadius;
        for (int lx = 0; lx < 16; lx++)
        {
            for (int lz = 0; lz < 16; lz++)
            {
                int x = pos.getMinBlockX() + lx;
                int z = pos.getMinBlockZ() + lz;
                int top = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
                if (top < chunk.getMinY()) continue;
                BlockPos topPos = new BlockPos(x, top, z);
                if (!chunk.getBlockState(topPos).is(Blocks.STONE)) continue;

                //Dry land or seabed is decided by the shoreline, not by height. The inner slope descends from the rim
                //at 940 all the way to the world bottom, so most of it is *below* the sea level while being perfectly
                //dry - keying grass to `y >= oceanLevel` grew grass only on the top half of it and left the rest bare
                //dirt. The shore is the rim's inner edge, which is the same radius the sea fill uses.
                double dx = x + 0.5;
                double dz = z + 0.5;
                boolean dry = dx * dx + dz * dz <= limit;
                chunk.setBlockState(topPos, dry ? grass : dirt, 0);
                for (int depth = 1; depth <= DIRT_DEPTH; depth++)
                {
                    BlockPos under = topPos.below(depth);
                    if (under.getY() < chunk.getMinY()) break;
                    if (!chunk.getBlockState(under).is(Blocks.STONE)) break;
                    chunk.setBlockState(under, dirt, 0);
                }
            }
        }
    }

    /** How many blocks of dirt lie under the grass. Vanilla's surface rule uses about this many. */
    private static final int DIRT_DEPTH = 3;

    /** Terrain from the noise generator, then the ocean on top of it. */
    @Override
    public @NonNull CompletableFuture<ChunkAccess> buildTerrain(@NonNull ChunkAccess chunk, @NonNull Blender blender,
                                                                @NonNull RandomState randomState,
                                                                @NonNull StructureManager structureManager,
                                                                @NonNull BiomeManager biomeManager,
                                                                @Nullable WorldGenRegion carverBiomeRegion,
                                                                @NonNull Set<Holder<Biome>> possibleBiomes)
    {
        return terrain.buildTerrain(chunk, blender, randomState, structureManager, biomeManager, carverBiomeRegion,
                                    possibleBiomes)
                      .thenApply(filled ->
                      {
                          //Soil first, then sea: the soil pass looks for solid ground, and once the water is in
                          //place the top of an ocean column is water rather than stone.
                          surfacePass(filled);
                          fillOcean(filled);
                          return filled;
                      });
    }

    /**
     * The sea: water above the flat sea floor, everywhere outside the crater's outer radius.
     *
     * <p>Only outside the crater's dry radius, and that is the whole point - the crater is a shaft, so it must stay
     * dry even though it is below sea level. The dry radius is the rim's inner edge ({@code outer_radius -
     * cliff_width}), not {@code outer_radius}: the cliff face between the two descends from the rim to the sea floor,
     * and the part of it below the waterline has to be under water, or the border reads as a wall of rock with a sea
     * beside it and no shore. Solid ground needs no test beyond the air check below, so the face is only filled where
     * it is actually hollow.
     *
     * <p>The test uses block centres, the same as {@link CraterDensity}, so the shoreline and the cliff foot agree to
     * the block.
     */
    private void fillOcean(ChunkAccess chunk)
    {
        if (oceanLevel <= floorHeight) return;
        LevelHeightAccessor levels = chunk.getHeightAccessorForGeneration();
        int bottom = Math.max(floorHeight + 1, levels.getMinY());
        int top = Math.min(oceanLevel, levels.getMaxY() - 1);
        if (bottom > top) return;

        BlockState water = Blocks.WATER.defaultBlockState();
        ChunkPos pos = chunk.getPos();
        double dryRadius = outerRadius - cliffWidth;
        double limit = dryRadius * dryRadius;
        for (int lx = 0; lx < 16; lx++)
        {
            for (int lz = 0; lz < 16; lz++)
            {
                int x = pos.getMinBlockX() + lx;
                int z = pos.getMinBlockZ() + lz;
                double dx = x + 0.5;
                double dz = z + 0.5;
                if (dx * dx + dz * dz <= limit) continue;   // inside the rim: no sea

                for (int y = bottom; y <= top; y++)
                {
                    BlockPos at = new BlockPos(x, y, z);
                    if (chunk.getBlockState(at).isAir()) chunk.setBlockState(at, water, 0);
                }
            }
        }
    }

    @Override
    public @NonNull BiomeSource getBiomeSource()
    {
        return biomeSource;
    }

    @Override
    public int getGenDepth()
    {
        return terrain.getGenDepth();
    }

    @Override
    public int getMinY()
    {
        return terrain.getMinY();
    }

    /** Reported to the level, so {@code getSeaLevel()} answers the ocean's surface rather than the 0 the fluid rule uses. */
    @Override
    public int getSeaLevel()
    {
        return oceanLevel;
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.@NonNull Types type, @NonNull LevelHeightAccessor heightAccessor,
                             @NonNull RandomState randomState)
    {
        return terrain.getBaseHeight(x, z, type, heightAccessor, randomState);
    }

    @Override
    public @NonNull NoiseColumn getBaseColumn(int x, int z, @NonNull LevelHeightAccessor heightAccessor,
                                              @NonNull RandomState randomState)
    {
        return terrain.getBaseColumn(x, z, heightAccessor, randomState);
    }

    @Override
    public void addDebugScreenInfo(@NonNull List<String> result, @NonNull RandomState randomState,
                                   @NonNull BlockPos feetPos, @NonNull SamplerContext samplerContext)
    {
        terrain.addDebugScreenInfo(result, randomState, feetPos, samplerContext);
    }

    @Override
    public void spawnOriginalMobs(@NonNull WorldGenRegion region)
    {
        terrain.spawnOriginalMobs(region);
    }

    /**
     * Decorates only the crater, never the ocean.
     *
     * <p>The biome is {@code minecraft:forest} everywhere, because a biome source cannot be a function of radius. Over
     * the sea that means vanilla would plant trees using {@code WORLD_SURFACE_WG}, which counts fluids - so the trees
     * would stand on the water, five hundred blocks above the sea floor they were meant to grow on. Rather than let
     * that happen, a chunk that contains any ocean column is left undecorated. The cost is a one-chunk ring without
     * trees at the rim, which is where a cliff is anyway.
     */
    @Override
    public void applyBiomeDecoration(@NonNull WorldGenLevel level, @NonNull ChunkAccess chunk,
                                     @NonNull StructureManager structureManager)
    {
        if (!hasOceanColumn(chunk.getPos())) terrain.applyBiomeDecoration(level, chunk, structureManager);
    }

    /** Whether any column of this chunk is sea rather than crater. */
    private boolean hasOceanColumn(ChunkPos pos)
    {
        double dryRadius = outerRadius - cliffWidth;
        double limit = dryRadius * dryRadius;
        for (int lx = 0; lx < 16; lx++)
        {
            for (int lz = 0; lz < 16; lz++)
            {
                double dx = pos.getMinBlockX() + lx + 0.5;
                double dz = pos.getMinBlockZ() + lz + 0.5;
                if (dx * dx + dz * dz > limit) return true;
            }
        }
        return false;
    }

    @Override
    public @NonNull ChunkGeneratorStructureState createState(@NonNull HolderLookup<StructureSet> structureSets,
                                                             @NonNull RandomState randomState, long legacyLevelSeed)
    {
        return terrain.createState(structureSets, randomState, legacyLevelSeed);
    }

    @Override
    public void validate()
    {
        terrain.validate();
    }

    @Override
    public @NonNull Optional<Identifier> getTypeNameForDataFixer()
    {
        return terrain.getTypeNameForDataFixer();
    }
}
