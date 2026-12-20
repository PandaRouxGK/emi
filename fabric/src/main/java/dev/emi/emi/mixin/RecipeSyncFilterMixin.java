package dev.emi.emi.mixin;

import java.util.ArrayList;
import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.emi.emi.runtime.EmiLog;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.impl.recipe.sync.ClientboundRecipeSyncPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;

/**
 * Filters recipes that cannot be encoded out of the Fabric recipe sync packet.
 * Some mods (e.g. Create's toolbox dyeing recipe) register a serializer backed by
 * a unit stream codec holding a single expected instance. Datapack recipes create
 * a different instance, which makes the codec throw and breaks the whole packet.
 */
@Mixin(targets = "net.fabricmc.fabric.impl.recipe.sync.RecipeSyncImpl")
public class RecipeSyncFilterMixin {

	@Redirect(method = "sendRecipes(Lnet/minecraft/server/level/ServerPlayer;Z)V",
		at = @At(value = "INVOKE", target = "Lnet/fabricmc/fabric/api/networking/v1/ServerPlayNetworking;send(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"))
	private static void emi$sendFilteredRecipes(ServerPlayer player, CustomPacketPayload payload) {
		if (payload instanceof ClientboundRecipeSyncPayload sync) {
			List<ClientboundRecipeSyncPayload.Entry> entries = new ArrayList<>();
			int skipped = 0;
			for (ClientboundRecipeSyncPayload.Entry entry : sync.entries()) {
				List<RecipeHolder<?>> recipes = new ArrayList<>();
				for (RecipeHolder<?> holder : entry.recipes()) {
					if (emi$canEncode(player.registryAccess(), entry.serializer(), holder)) {
						recipes.add(holder);
					} else {
						skipped++;
					}
				}
				if (!recipes.isEmpty()) {
					entries.add(new ClientboundRecipeSyncPayload.Entry(entry.serializer(), recipes));
				}
			}
			if (skipped > 0) {
				EmiLog.LOG.debug("[EMI] Skipped {} recipe(s) that could not be encoded for recipe sync", skipped);
			}
			if (!entries.isEmpty()) {
				ServerPlayNetworking.send(player, new ClientboundRecipeSyncPayload(entries));
			}
			return;
		}
		ServerPlayNetworking.send(player, payload);
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static boolean emi$canEncode(RegistryAccess registries, RecipeSerializer<?> serializer, RecipeHolder<?> holder) {
		ByteBuf raw = Unpooled.buffer(256);
		try {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(raw, registries);
			((StreamCodec) serializer.streamCodec()).encode(buf, holder.value());
			return true;
		} catch (Exception t) {
			Identifier id = holder.id().identifier();
			Identifier serializerId = BuiltInRegistries.RECIPE_SERIALIZER.getKey(serializer);
			EmiLog.LOG.debug("[EMI] Skipping recipe sync for '{}' (serializer '{}'): {}", id, serializerId, t.getMessage());
			return false;
		} finally {
			raw.release();
		}
	}
}
