package org.randomcodemonkey.shadesql.service;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** A PostgreSQL StartupMessage, enough of the protocol to route by database name. */
final class StartupPacket {

  static final int SSL_REQUEST = 80877103;
  static final int GSSENC_REQUEST = 80877104;
  static final int CANCEL_REQUEST = 80877102;
  static final int PROTOCOL_3 = 196608;

  final int code;
  final Map<String, String> params;

  StartupPacket(int code, Map<String, String> params) {
    this.code = code;
    this.params = params;
  }

  static StartupPacket read(DataInputStream in) throws IOException {
    int length = in.readInt();
    int code = in.readInt();
    if (code == SSL_REQUEST || code == CANCEL_REQUEST || code == GSSENC_REQUEST) {
      if (code == CANCEL_REQUEST && length > 8) {
        in.readNBytes(length - 8);
      }
      return new StartupPacket(code, new LinkedHashMap<>());
    }
    if (length < 9 || length > 10000) {
      throw new IOException("invalid startup packet length " + length);
    }
    byte[] body = in.readNBytes(length - 8);
    Map<String, String> params = new LinkedHashMap<>();
    int offset = 0;
    while (offset < body.length) {
      int keyEnd = indexOfZero(body, offset);
      if (keyEnd < 0 || keyEnd == offset) {
        break;
      }
      String key = new String(body, offset, keyEnd - offset, StandardCharsets.UTF_8);
      offset = keyEnd + 1;
      int valueEnd = indexOfZero(body, offset);
      if (valueEnd < 0) {
        break;
      }
      String value = new String(body, offset, valueEnd - offset, StandardCharsets.UTF_8);
      offset = valueEnd + 1;
      params.put(key, value);
    }
    return new StartupPacket(code, params);
  }

  byte[] encode() {
    ByteArrayOutputStream payload = new ByteArrayOutputStream();
    payload.write((code >>> 24) & 0xff);
    payload.write((code >>> 16) & 0xff);
    payload.write((code >>> 8) & 0xff);
    payload.write(code & 0xff);
    for (Map.Entry<String, String> entry : params.entrySet()) {
      writeCString(payload, entry.getKey());
      writeCString(payload, entry.getValue());
    }
    payload.write(0);
    byte[] body = payload.toByteArray();
    int length = body.length + 4;
    byte[] message = new byte[length];
    message[0] = (byte) (length >>> 24);
    message[1] = (byte) (length >>> 16);
    message[2] = (byte) (length >>> 8);
    message[3] = (byte) length;
    System.arraycopy(body, 0, message, 4, body.length);
    return message;
  }

  /** A PostgreSQL ErrorResponse (type E), used when there is no matching database. */
  static byte[] error(String sqlState, String message) {
    ByteArrayOutputStream payload = new ByteArrayOutputStream();
    payload.write('S');
    writeCString(payload, "FATAL");
    payload.write('V');
    writeCString(payload, "FATAL");
    payload.write('C');
    writeCString(payload, sqlState);
    payload.write('M');
    writeCString(payload, message);
    payload.write(0);
    byte[] body = payload.toByteArray();
    int length = body.length + 4;
    byte[] out = new byte[length + 1];
    out[0] = 'E';
    out[1] = (byte) (length >>> 24);
    out[2] = (byte) (length >>> 16);
    out[3] = (byte) (length >>> 8);
    out[4] = (byte) length;
    System.arraycopy(body, 0, out, 5, body.length);
    return out;
  }

  private static void writeCString(ByteArrayOutputStream out, String value) {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    out.write(bytes, 0, bytes.length);
    out.write(0);
  }

  private static int indexOfZero(byte[] bytes, int from) {
    for (int i = from; i < bytes.length; i++) {
      if (bytes[i] == 0) {
        return i;
      }
    }
    return -1;
  }
}
