package com.baseline.gametest;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Minimal Source RCON client, for driving a real server from the tests. */
final class Rcon implements AutoCloseable
{
	private final Socket socket;
	private final DataInputStream in;
	private final OutputStream out;
	private int nextId = 1;
	
	Rcon(String host, int port, String password) throws IOException
	{
		socket = new Socket(host, port);
		socket.setSoTimeout(10_000);
		in = new DataInputStream(socket.getInputStream());
		out = socket.getOutputStream();
		send(3, password);
		if(read() == -1)
			throw new IOException("RCON authentication failed");
	}
	
	synchronized String command(String command)
	{
		try
		{
			send(2, command);
			read();
			return lastBody;
		}catch(IOException e)
		{
			throw new RuntimeException("RCON: " + command, e);
		}
	}
	
	private String lastBody = "";
	
	private void send(int type, String body) throws IOException
	{
		byte[] b = body.getBytes(StandardCharsets.UTF_8);
		ByteBuffer buf = ByteBuffer.allocate(14 + b.length)
			.order(ByteOrder.LITTLE_ENDIAN);
		buf.putInt(10 + b.length).putInt(nextId++).putInt(type).put(b)
			.put((byte)0).put((byte)0);
		out.write(buf.array());
		out.flush();
	}
	
	/** Reads one packet, returns its request id (-1 = auth failure). */
	private int read() throws IOException
	{
		byte[] head = new byte[12];
		in.readFully(head);
		ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
		int len = h.getInt();
		int id = h.getInt();
		h.getInt();
		byte[] rest = new byte[len - 8];
		in.readFully(rest);
		lastBody = new String(rest, 0, Math.max(0, rest.length - 2),
			StandardCharsets.UTF_8);
		return id;
	}
	
	@Override
	public void close() throws IOException
	{
		socket.close();
	}
}
