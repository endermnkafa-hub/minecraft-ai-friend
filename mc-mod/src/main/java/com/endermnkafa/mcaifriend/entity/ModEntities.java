package com.endermnkafa.mcaifriend.entity;

import com.endermnkafa.mcaifriend.McAiFriendMod;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, McAiFriendMod.MOD_ID);

    public static final RegistryObject<EntityType<KayaEntity>> KAYA =
            ENTITY_TYPES.register("kaya", () -> EntityType.Builder
                    .of(KayaEntity::new, MobCategory.CREATURE)
                    .sized(0.6F, 1.8F)
                    .clientTrackingRange(10)
                    .build("kaya"));

    public static void register(IEventBus modEventBus) {
        ENTITY_TYPES.register(modEventBus);
    }
}
