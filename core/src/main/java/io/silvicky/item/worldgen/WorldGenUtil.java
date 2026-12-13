package io.silvicky.item.worldgen;

import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseRouterData;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

public class WorldGenUtil
{
    public static RandomState getNoise(HolderGetter<NormalNoise> noises, long levelSeed, ChunkGenerator generator)
    {
        if(generator instanceof DecayWorldGen decayWorldGen)return decayWorldGen.noise(noises, levelSeed);
        //A none router has nothing to sample, so the only thing a decay rule takes from this state is the
        //positional random factory, which is derived from the seed alone. The generator's own bounds are
        //passed anyway so the surface system agrees with the world it describes.
        return new RandomState(noises, levelSeed, false, NoiseRouterData.none(),
                new VerticalAnchor.Context(generator.getMinY(), generator.getGenDepth(), generator.getSeaLevel()));
    }
}
