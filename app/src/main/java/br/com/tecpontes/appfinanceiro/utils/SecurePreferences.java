package br.com.tecpontes.appfinanceiro.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

/**
 * Centraliza a criação de {@link SharedPreferences} criptografadas usando uma
 * chave mestra do Android Keystore (AES-256-GCM).
 *
 * <p>Em caso de Keystore corrompido, o arquivo é recriado uma vez. Se ainda assim
 * não for possível abrir, recorre a um arquivo não criptografado para não
 * inutilizar o aplicativo — situação rara que deve ser monitorada nos logs.</p>
 */
public final class SecurePreferences {

    private static final String TAG = "SecurePreferences";
    private static final String MASTER_KEY_ALIAS = "app_financeiro_master_key";

    private SecurePreferences() {
    }

    @NonNull
    public static SharedPreferences get(@NonNull Context context, @NonNull String fileName) {
        Context appContext = context.getApplicationContext();
        try {
            return create(appContext, fileName);
        } catch (Exception first) {
            Log.e(TAG, "Falha ao abrir prefs criptografadas; recriando " + fileName, first);
            appContext.deleteSharedPreferences(fileName);
            try {
                return create(appContext, fileName);
            } catch (Exception second) {
                // Último recurso: não deixa o app inutilizável se o Keystore falhar.
                Log.e(TAG, "Keystore indisponível; usando prefs não criptografadas", second);
                return appContext.getSharedPreferences(fileName + "_plain", Context.MODE_PRIVATE);
            }
        }
    }

    private static SharedPreferences create(Context context, String fileName) throws Exception {
        MasterKey masterKey = new MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();
        return EncryptedSharedPreferences.create(
                context,
                fileName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
    }
}
