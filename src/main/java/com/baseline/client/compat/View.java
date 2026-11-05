package com.baseline.client.compat;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;

/**
 * The camera of the last rendered frame, for turning world positions into
 * HUD coordinates. Each version family feeds it: 1.21.11 captures the
 * matrices the level was drawn with (view bobbing included), 26.x reads the
 * camera when the HUD paints ({@link Compat#updateView()}).
 */
public final class View
{
	private static final Matrix4f VIEW_PROJ = new Matrix4f();
	private static final Vector4f V = new Vector4f();
	private static double camX, camY, camZ;
	private static boolean ready;
	
	private View()
	{}
	
	/** Projection and view rotation as the level renderer uses them. */
	public static void set(Matrix4fc projection, Matrix4fc viewRotation,
		double x, double y, double z)
	{
		VIEW_PROJ.set(projection).mul(viewRotation);
		setCamera(x, y, z);
	}
	
	/** Already-combined projection * view rotation. */
	public static void setCombined(Matrix4fc viewProjection, double x,
		double y, double z)
	{
		VIEW_PROJ.set(viewProjection);
		setCamera(x, y, z);
	}
	
	private static void setCamera(double x, double y, double z)
	{
		camX = x;
		camY = y;
		camZ = z;
		ready = true;
	}
	
	public static boolean ready()
	{
		return ready;
	}
	
	public static double camX()
	{
		return camX;
	}
	
	public static double camY()
	{
		return camY;
	}
	
	public static double camZ()
	{
		return camZ;
	}
	
	/**
	 * World point to HUD coordinates: out[0], out[1] in GUI pixels. False if
	 * the point is behind the camera (out is then undefined).
	 */
	public static boolean project(double x, double y, double z, float[] out)
	{
		V.set((float)(x - camX), (float)(y - camY), (float)(z - camZ), 1f);
		VIEW_PROJ.transform(V);
		if(V.w <= 0.05f)
			return false;
		var window = Minecraft.getInstance().getWindow();
		out[0] = (V.x / V.w + 1f) * 0.5f * window.getGuiScaledWidth();
		out[1] = (1f - V.y / V.w) * 0.5f * window.getGuiScaledHeight();
		return true;
	}
	
	/** Clip-space w of the near plane used for framing. */
	private static final float NEAR_W = 0.05f;
	/** Corners in clip space: x, y, w per corner (render thread only). */
	private static final float[] CLIP = new float[24];
	private static final float[] FRONT = new float[8];
	
	/**
	 * Screen rectangle around a world box: out = {minX, minY, maxX, maxY}.
	 * A box that straddles the camera's near plane (a target in melee
	 * range) is clipped in clip space, not dropped: corners in front are
	 * projected, and every edge crossing the plane adds the point where it
	 * crosses. False only when the whole box is behind the camera.
	 */
	public static boolean frame(AABB box, float[] out)
	{
		for(int i = 0; i < 8; i++)
		{
			V.set((float)(((i & 1) == 0 ? box.minX : box.maxX) - camX),
				(float)(((i & 2) == 0 ? box.minY : box.maxY) - camY),
				(float)(((i & 4) == 0 ? box.minZ : box.maxZ) - camZ), 1f);
			VIEW_PROJ.transform(V);
			CLIP[i * 3] = V.x;
			CLIP[i * 3 + 1] = V.y;
			CLIP[i * 3 + 2] = V.w;
		}
		out[0] = out[1] = Float.MAX_VALUE;
		out[2] = out[3] = -Float.MAX_VALUE;
		boolean any = false;
		for(int i = 0; i < 8; i++)
			if(CLIP[i * 3 + 2] > NEAR_W)
			{
				include(CLIP[i * 3], CLIP[i * 3 + 1], CLIP[i * 3 + 2], out);
				any = true;
			}
		if(!any)
			return false;
		// the 12 edges: corner pairs that differ in exactly one axis bit
		for(int a = 0; a < 8; a++)
			for(int bit = 1; bit < 8; bit <<= 1)
			{
				int b = a | bit;
				if(b == a)
					continue;
				float wa = CLIP[a * 3 + 2], wb = CLIP[b * 3 + 2];
				if((wa > NEAR_W) == (wb > NEAR_W))
					continue;
				float t = (NEAR_W - wa) / (wb - wa);
				include(CLIP[a * 3] + (CLIP[b * 3] - CLIP[a * 3]) * t,
					CLIP[a * 3 + 1] + (CLIP[b * 3 + 1] - CLIP[a * 3 + 1]) * t,
					NEAR_W, out);
			}
		// clipped points can land far off-screen: keep the rect sane
		var window = Minecraft.getInstance().getWindow();
		int w = window.getGuiScaledWidth(), h = window.getGuiScaledHeight();
		out[0] = Math.max(out[0], -w);
		out[1] = Math.max(out[1], -h);
		out[2] = Math.min(out[2], 2 * w);
		out[3] = Math.min(out[3], 2 * h);
		return true;
	}
	
	private static void include(float x, float y, float w, float[] out)
	{
		var window = Minecraft.getInstance().getWindow();
		float sx = (x / w + 1f) * 0.5f * window.getGuiScaledWidth();
		float sy = (1f - y / w) * 0.5f * window.getGuiScaledHeight();
		out[0] = Math.min(out[0], sx);
		out[1] = Math.min(out[1], sy);
		out[2] = Math.max(out[2], sx);
		out[3] = Math.max(out[3], sy);
	}
}
