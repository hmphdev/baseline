package com.baseline.client.sequence;

/**
 * The one 128-bit generator behind every named loot sequence:
 * Minecraft's Xoroshiro128++, exactly as {@code Xoroshiro128PlusPlus.next()}
 * and {@code XoroshiroRandomSource.nextInt(int)} implement it in 1.21.11
 * (verified against the client and server bytecode).
 *
 * <p>{@code nextInt(bound)} draws a 64-bit roll, takes the low 32 bits of
 * {@code (roll & 0xFFFFFFFF) * bound}, and while those are below
 * {@code remainderUnsigned(-bound, bound)} draws again; the output is the
 * high 32 bits of the last product. A re-draw consumes an extra roll whose
 * product's low bits are only used for the next threshold check — this is
 * the exact draw count the solver models.
 *
 * <p>{@code nextFloat()} is the top 24 bits of the roll, times 2^-24.
 */
public final class XoRo
{
	/** Vanilla's all-zero fix-up. */
	private static final long ZERO_LO = -7046029254386353131L;
	private static final long ZERO_HI = 7640891576956012809L;

	private long lo, hi;

	public XoRo(long lo, long hi)
	{
		if(lo == 0 && hi == 0)
		{
			lo = ZERO_LO;
			hi = ZERO_HI;
		}
		this.lo = lo;
		this.hi = hi;
	}

	public long lo()
	{
		return lo;
	}

	public long hi()
	{
		return hi;
	}

	/** Xoroshiro128++ next(). */
	public long next()
	{
		long l = lo, h = hi;
		long result = Long.rotateLeft(l + h, 17) + l;
		long nh = l ^ h;
		lo = Long.rotateLeft(l, 49) ^ nh ^ (nh << 21);
		hi = Long.rotateLeft(nh, 28);
		return result;
	}

	public int nextInt()
	{
		return (int)next();
	}

	/** XoroshiroRandomSource.nextInt(bound). */
	public int nextInt(int bound)
	{
		long r = Integer.remainderUnsigned(-bound, bound);
		long draw = next();
		long p = (draw & 0xFFFFFFFFL) * bound;
		while((p & 0xFFFFFFFFL) < r)
		{
			draw = next();
			p = (draw & 0xFFFFFFFFL) * bound;
		}
		return (int)(p >>> 32);
	}

	/** XoroshiroRandomSource.nextFloat(): top 24 bits times 2^-24. */
	public float nextFloat()
	{
		return (next() >>> 40) * 0x1.0p-24f;
	}

	/** RandomSource.nextIntBetweenInclusive / Mth.randomBetweenInclusive. */
	public int between(int min, int max)
	{
		return nextInt(max - min + 1) + min;
	}

	/** Vanilla's stafford-13 mix (RandomSupport.mixStafford13). */
	public static long mixStafford13(long x)
	{
		x ^= x >>> 30;
		x *= -4658895280553007687L;
		x ^= x >>> 27;
		x *= -7723592293110705685L;
		x ^= x >>> 31;
		return x;
	}

	/**
	 * The initial state a named sequence starts from, given the world seed
	 * — {@code RandomSequences.createSequence} exactly: key = worldSeed ^
	 * salt (vanilla defaults: salt 0, includeWorldSeed, includeSequenceId),
	 * upgraded to 128 bits, xored with MD5 of the sequence name, then mixed.
	 */
	public static XoRo sequence(String name, long worldSeed)
	{
		return sequence(name, worldSeed, 0, true, true);
	}

	/**
	 * Full form. {@code includeWorldSeed}/{@code includeSequenceId} are the
	 * saved-data flags; vanilla worlds use both true and salt 0.
	 */
	public static XoRo sequence(String name, long worldSeed, int salt,
		boolean includeWorldSeed, boolean includeSequenceId)
	{
		long key = (includeWorldSeed ? worldSeed : 0) ^ salt;
		// upgradeSeedTo128bitUnmixed
		long lo = key ^ 7640891576956012809L;
		long hi = key + -7046029254386353131L;
		if(includeSequenceId)
		{
			java.security.MessageDigest md5;
			try
			{
				md5 = java.security.MessageDigest.getInstance("MD5");
			}catch(java.security.NoSuchAlgorithmException e)
			{
				throw new IllegalStateException(e);
			}
			byte[] d = md5.digest(name.getBytes(java.nio.charset.StandardCharsets.UTF_8));
			long hLo = 0, hHi = 0;
			for(int i = 0; i < 8; i++)
			{
				hLo = hLo << 8 | d[i] & 0xFFL;
				hHi = hHi << 8 | d[8 + i] & 0xFFL;
			}
			lo ^= hLo;
			hi ^= hHi;
		}
		// mixed()
		return new XoRo(mixStafford13(lo), mixStafford13(hi));
	}

	@Override
	public boolean equals(Object o)
	{
		return o instanceof XoRo x && x.lo == lo && x.hi == hi;
	}

	@Override
	public int hashCode()
	{
		return java.util.Objects.hash(lo, hi);
	}

	@Override
	public String toString()
	{
		return String.format("%016x %016x", lo, hi);
	}
}
