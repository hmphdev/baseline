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
	
	/**
	 * Screen rectangle around a world box: out = {minX, minY, maxX, maxY}.
	 * False if any corner is behind the camera (the box is then too close or
	 * off-screen to frame sensibly).
	 */
	public static boolean frame(AABB box, float[] out)
	{
		float[] p = new float[2];
		out[0] = out[1] = Float.MAX_VALUE;
		out[2] = out[3] = -Float.MAX_VALUE;
		for(int i = 0; i < 8; i++)
		{
			double x = (i & 1) == 0 ? box.minX : box.maxX;
			double y = (i & 2) == 0 ? box.minY : box.maxY;
			double z = (i & 4) == 0 ? box.minZ : box.maxZ;
			if(!project(x, y, z, p))
				return false;
			out[0] = Math.min(out[0], p[0]);
			out[1] = Math.min(out[1], p[1]);
			out[2] = Math.max(out[2], p[0]);
			out[3] = Math.max(out[3], p[1]);
		}
		return true;
	}
}
