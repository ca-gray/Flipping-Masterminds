package com.flippingmasterminds;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** Handing work to the plugin's background threads. */
final class Tasks
{
	private Tasks()
	{
	}

	/** Run {@code task} on {@code executor}; false, and nothing run, if it is shutting down. */
	static boolean run(Executor executor, Runnable task)
	{
		try
		{
			executor.execute(task);
			return true;
		}
		catch (RejectedExecutionException e)
		{
			return false;
		}
	}
}
