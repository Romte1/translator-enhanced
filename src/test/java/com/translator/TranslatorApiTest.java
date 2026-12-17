package com.translator;

import com.google.gson.Gson;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class TranslatorApiTest
{
	@Test
	public void successfulFlushClearsOnlyTheSentSnapshot() throws Exception
	{
		AtomicInteger posts = new AtomicInteger();
		TranslatorAPI[] holder = new TranslatorAPI[1];
		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain ->
			{
				Request request = chain.request();
				if ("POST".equals(request.method()))
				{
					posts.incrementAndGet();
					holder[0].collect(TranslationType.DIALOGUE, "new text");
				}
				return response(request);
			})
			.build();
		TranslatorAPI api = new TranslatorAPI();
		holder[0] = api;
		setField(api, "client", client);
		api.setTextCaptureEnabled(true);
		api.collect(TranslationType.DIALOGUE, "first text");

		api.flushCollectedTexts();

		assertEquals(1, posts.get());
		Set<?> remaining = (Set<?>) getField(api, "collectedTexts");
		assertEquals(Collections.singleton("dialogue;new text"), remaining);

		api.flushCollectedTexts();
		assertEquals(2, posts.get());
		assertEquals(0, ((Set<?>) getField(api, "collectedTexts")).size());
	}

	@Test
	public void malformedManifestIsRejectedAsIoException() throws Exception
	{
		TranslatorAPI api = new TranslatorAPI();
		OkHttpClient client = new OkHttpClient.Builder()
			.addInterceptor(chain -> response(chain.request(),
				"{\"schemaVersion\":null,\"files\":{}}"))
			.build();
		setField(api, "client", client);
		setField(api, "gson", new Gson());

		try
		{
			api.downloadCurated(TranslationType.DIALOGUE,
				TranslatorConfig.Language.spanish, null);
			fail("malformed manifest should be rejected");
		}
		catch (IOException expected)
		{
			// expected
		}
	}

	private static Response response(Request request)
	{
		return response(request, "{}");
	}

	private static Response response(Request request, String body)
	{
		return new Response.Builder()
			.request(request)
			.protocol(Protocol.HTTP_1_1)
			.code(200)
			.message("OK")
			.body(ResponseBody.create(MediaType.parse("application/json"), body))
			.build();
	}

	private static void setField(Object target, String name, Object value) throws Exception
	{
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static Object getField(Object target, String name) throws Exception
	{
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(target);
	}
}
