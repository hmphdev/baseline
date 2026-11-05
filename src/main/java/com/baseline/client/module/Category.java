package com.baseline.client.module;

public enum Category
{
	COMBAT("Combat"),
	CLIENT("Client");
	
	private final String label;
	
	Category(String label)
	{
		this.label = label;
	}
	
	@Override
	public String toString()
	{
		return label;
	}
}
