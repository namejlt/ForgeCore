package com.forgecore.app.security;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
public class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
  private final byte[] body;
  public CachedBodyHttpServletRequest(HttpServletRequest request, byte[] body) { super(request); this.body = body; }
  @Override public ServletInputStream getInputStream() { ByteArrayInputStream input = new ByteArrayInputStream(body); return new ServletInputStream() { public int read() { return input.read(); } public boolean isFinished() { return input.available() == 0; } public boolean isReady() { return true; } public void setReadListener(ReadListener listener) {} }; }
  @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8)); }
  public byte[] getBody() { return body; }
}
