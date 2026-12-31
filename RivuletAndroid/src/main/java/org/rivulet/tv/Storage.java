// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONObject;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Storage {
    private static final String KEY="rivulet.tv.sources";
    private final SharedPreferences preferences;
    final String device;
    Storage(Context context) {
        preferences=context.getSharedPreferences("settings",Context.MODE_PRIVATE);
        device=preferences.getString("device",UUID.randomUUID().toString());
        preferences.edit().putString("device",device).apply();
    }
    private SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY)) return (SecretKey)store.getKey(KEY,null);
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    Server read() throws Exception {
        String data=preferences.getString("data",null);
        if (data==null) return new Server("","","",device);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(preferences.getString("iv",""),Base64.NO_WRAP)));
        JSONObject config=new JSONObject(new String(cipher.doFinal(Base64.decode(data,Base64.NO_WRAP)),"UTF-8"));
        return new Server(config.getString("base"),config.getString("token"),config.getString("tv"),device,config.optString("lan",""));
    }
    void save(Server server) throws Exception {
        JSONObject config=new JSONObject().put("base",server.base).put("token",server.token).put("tv",server.tv).put("lan",server.lan);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key());
        String data=Base64.encodeToString(cipher.doFinal(config.toString().getBytes("UTF-8")),Base64.NO_WRAP);
        preferences.edit().putString("data",data).putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)).apply();
    }
    void clear() { preferences.edit().remove("data").remove("iv").apply(); }
}
