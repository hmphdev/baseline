package com.baseline.client.event;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Tiny type-keyed publish/subscribe hub. Listeners for an event type run in
 * subscription order. Subscribing returns a handle that removes the listener.
 */
public final class EventBus
{
	private final Map<Class<?>, CopyOnWriteArrayList<Consumer<Object>>> listeners =
		new ConcurrentHashMap<>();
	
	@SuppressWarnings("unchecked")
	public <E> Runnable subscribe(Class<E> type, Consumer<? super E> listener)
	{
		Consumer<Object> erased = e -> ((Consumer<Object>)listener).accept(e);
		listeners.computeIfAbsent(type, t -> new CopyOnWriteArrayList<>())
			.add(erased);
		return () -> listeners.get(type).remove(erased);
	}
	
	public <E> E post(E event)
	{
		CopyOnWriteArrayList<Consumer<Object>> list =
			listeners.get(event.getClass());
		if(list != null)
			for(Consumer<Object> l : list)
				l.accept(event);
		return event;
	}
}
