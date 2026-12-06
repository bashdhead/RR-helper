package com.rr.helper;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import androidx.preference.PreferenceManager;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class DesktopSecrets {
    private static final String ALIAS="rr-helper-local-vnc";
    static synchronized String password(Context context,String id) throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        if(!store.containsAlias(ALIAS)) {
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            generator.generateKey();
        }
        SecretKey key=(SecretKey)store.getKey(ALIAS,null);
        String pref="rr-desktop-password-"+id;
        String saved=PreferenceManager.getDefaultSharedPreferences(context).getString(pref,null);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        if(saved!=null) {
            String[] parts=saved.split(":",2);
            cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.US_ASCII);
        }
        SecureRandom random=new SecureRandom();String alphabet="ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";StringBuilder password=new StringBuilder();
        for(int i=0;i<8;i++)password.append(alphabet.charAt(random.nextInt(alphabet.length())));
        cipher.init(Cipher.ENCRYPT_MODE,key);
        String encrypted=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(password.toString().getBytes(StandardCharsets.US_ASCII)),Base64.NO_WRAP);
        if(!PreferenceManager.getDefaultSharedPreferences(context).edit().putString(pref,encrypted).commit())throw new java.io.IOException("Could not save the VNC credential.");
        return password.toString();
    }
}
