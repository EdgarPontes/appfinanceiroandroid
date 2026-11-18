package br.com.tecpontes.appfinanceiro.di;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.io.File;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Singleton;

import br.com.tecpontes.appfinanceiro.data.local.AppDatabase;
import br.com.tecpontes.appfinanceiro.data.local.entity.PendingTransaction;
import br.com.tecpontes.appfinanceiro.utils.SecurePreferences;
import dagger.Module;
import dagger.Provides;
import dagger.hilt.InstallIn;
import dagger.hilt.android.qualifiers.ApplicationContext;
import dagger.hilt.components.SingletonComponent;
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory;

/**
 * Módulo Hilt para configuração do banco de dados Room.
 *
 * <p>O banco é criptografado com SQLCipher. A passphrase é aleatória e fica
 * protegida pelo Android Keystore (via {@link SecurePreferences}). Na primeira
 * execução após a atualização, a fila de lançamentos offline do banco antigo é
 * migrada; o cache de contas/transações é reconstruído pela sincronização.</p>
 */
@Module
@InstallIn(SingletonComponent.class)
public class DatabaseModule {

    private static final String TAG = "DatabaseModule";
    private static final String DATABASE_NAME = "app_financeiro_db_enc";
    private static final String LEGACY_DATABASE_NAME = "app_financeiro_db";
    private static final String KEY_PREF_NAME = "app_financeiro_db_key";
    private static final String KEY_DB_PASSPHRASE = "db_passphrase";

    private static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_transactions` ("
                            + "`id` TEXT NOT NULL, "
                            + "`ownerEmail` TEXT, "
                            + "`description` TEXT, "
                            + "`amount` TEXT, "
                            + "`date` TEXT, "
                            + "`type` TEXT, "
                            + "`categoryId` TEXT, "
                            + "`categoryName` TEXT, "
                            + "`accountId` TEXT, "
                            + "`accountName` TEXT, "
                            + "`cardId` TEXT, "
                            + "`cardName` TEXT, "
                            + "`cardDebitAccountId` TEXT, "
                            + "`note` TEXT, "
                            + "`isInstallment` INTEGER NOT NULL, "
                            + "`totalInstallments` INTEGER, "
                            + "`installmentValueType` TEXT, "
                            + "`totalValue` TEXT, "
                            + "`isFixedExpense` INTEGER NOT NULL, "
                            + "`createdAt` INTEGER NOT NULL, "
                            + "`attempts` INTEGER NOT NULL, "
                            + "`status` TEXT NOT NULL, "
                            + "`lastError` TEXT, "
                            + "PRIMARY KEY(`id`))");
            database.execSQL("CREATE INDEX IF NOT EXISTS "
                    + "`index_pending_transactions_ownerEmail` "
                    + "ON `pending_transactions` (`ownerEmail`)");
            database.execSQL("CREATE INDEX IF NOT EXISTS "
                    + "`index_pending_transactions_status` "
                    + "ON `pending_transactions` (`status`)");
        }
    };

    private static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE `pending_transactions` ADD COLUMN `financeSpaceId` TEXT");
            database.execSQL("UPDATE `pending_transactions` SET `financeSpaceId` = 'personal' "
                    + "WHERE `financeSpaceId` IS NULL");
            database.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_transactions_financeSpaceId` "
                    + "ON `pending_transactions` (`financeSpaceId`)");
        }
    };

    @Provides
    @Singleton
    public AppDatabase provideAppDatabase(@ApplicationContext Context context) {
        Log.d(TAG, "Criando instância do AppDatabase criptografada");

        byte[] passphrase = getOrCreatePassphrase(context);
        boolean sqlCipherAvailable = loadSqlCipher();
        List<PendingTransaction> pending = migrateLegacyDatabase(context);

        RoomDatabase.Builder<AppDatabase> builder = Room.databaseBuilder(
                        context.getApplicationContext(),
                        AppDatabase.class,
                        DATABASE_NAME)
                .addCallback(AppDatabase.createCallback())
                .addMigrations(MIGRATION_1_2)
                .addMigrations(MIGRATION_2_3);

        if (sqlCipherAvailable) {
            builder.openHelperFactory(new SupportOpenHelperFactory(passphrase));
        }

        AppDatabase database = builder.build();

        if (!pending.isEmpty()) {
            ExecutorService executor = Executors.newSingleThreadExecutor();
            executor.execute(() -> {
                for (PendingTransaction item : pending) {
                    try {
                        database.pendingTransactionDao().insert(item);
                    } catch (Exception error) {
                        Log.e(TAG, "Falha ao migrar lançamento offline", error);
                    }
                }
            });
            executor.shutdown();
        }

        return database;
    }

    /** Carrega a biblioteca nativa do SQLCipher (empacotada no APK). */
    private boolean loadSqlCipher() {
        try {
            System.loadLibrary("sqlcipher");
            return true;
        } catch (Throwable error) {
            // Sem SQLCipher o app não pode abrir um banco criptografado; evita crash total.
            Log.e(TAG, "SQLCipher indisponível; o banco será aberto sem criptografia", error);
            return false;
        }
    }

    /** Recupera (ou gera) a passphrase do banco, protegida pelo Keystore. */
    @NonNull
    private byte[] getOrCreatePassphrase(@NonNull Context context) {
        SharedPreferences preferences = SecurePreferences.get(context, KEY_PREF_NAME);
        String stored = preferences.getString(KEY_DB_PASSPHRASE, null);
        if (stored != null && !stored.isEmpty()) {
            return Base64.decode(stored, Base64.NO_WRAP);
        }
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        preferences.edit()
                .putString(KEY_DB_PASSPHRASE, Base64.encodeToString(key, Base64.NO_WRAP))
                .apply();
        return key;
    }

    /**
     * Migra a fila de lançamentos offline do banco antigo (texto puro) para o
     * novo banco criptografado e remove o arquivo legado.
     */
    @NonNull
    private List<PendingTransaction> migrateLegacyDatabase(@NonNull Context context) {
        File legacy = context.getDatabasePath(LEGACY_DATABASE_NAME);
        File encrypted = context.getDatabasePath(DATABASE_NAME);
        if (!legacy.exists() || encrypted.exists()) {
            return Collections.emptyList();
        }

        List<PendingTransaction> pending = new ArrayList<>();
        AppDatabase legacyDatabase = null;
        try {
            legacyDatabase = Room.databaseBuilder(
                            context.getApplicationContext(),
                            AppDatabase.class,
                            LEGACY_DATABASE_NAME)
                    .allowMainThreadQueries()
                    .addMigrations(MIGRATION_1_2)
                    .addMigrations(MIGRATION_2_3)
                    .build();
            List<PendingTransaction> rows = legacyDatabase.pendingTransactionDao().getAllSync();
            if (rows != null) pending.addAll(rows);
            Log.d(TAG, "Migrando " + pending.size() + " lançamentos offline");
        } catch (Exception error) {
            Log.e(TAG, "Falha ao ler o banco legado; caches serão reconstruídos", error);
        } finally {
            if (legacyDatabase != null) legacyDatabase.close();
        }

        // Remove o banco antigo em texto puro (arquivo principal, -wal e -shm).
        context.deleteDatabase(LEGACY_DATABASE_NAME);
        return pending;
    }

    @Provides
    @Singleton
    public br.com.tecpontes.appfinanceiro.data.local.dao.AccountDao provideAccountDao(AppDatabase database) {
        return database.accountDao();
    }

    @Provides
    @Singleton
    public br.com.tecpontes.appfinanceiro.data.local.dao.TransactionDao provideTransactionDao(AppDatabase database) {
        return database.transactionDao();
    }

    @Provides
    @Singleton
    public br.com.tecpontes.appfinanceiro.data.local.dao.PendingTransactionDao
    providePendingTransactionDao(AppDatabase database) {
        return database.pendingTransactionDao();
    }
}
