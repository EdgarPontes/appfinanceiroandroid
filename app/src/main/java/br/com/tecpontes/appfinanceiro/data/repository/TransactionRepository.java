package br.com.tecpontes.appfinanceiro.data.repository;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import br.com.tecpontes.appfinanceiro.data.local.dao.TransactionDao;
import br.com.tecpontes.appfinanceiro.data.local.entity.PendingTransaction;
import br.com.tecpontes.appfinanceiro.data.local.entity.Transaction;
import br.com.tecpontes.appfinanceiro.model.TransactionDto;
import br.com.tecpontes.appfinanceiro.model.TransactionListItemDto;
import br.com.tecpontes.appfinanceiro.model.BalanceHistoryDto;
import br.com.tecpontes.appfinanceiro.model.ReconciliationRequestDto;
import br.com.tecpontes.appfinanceiro.model.TransactionWriteDto;
import br.com.tecpontes.appfinanceiro.model.TransactionTransferRequestDto;
import br.com.tecpontes.appfinanceiro.network.ApiService;
import br.com.tecpontes.appfinanceiro.utils.ApiErrorUtils;
import br.com.tecpontes.appfinanceiro.utils.NetworkErrors;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.inject.Inject;
import javax.inject.Singleton;
import dagger.hilt.android.qualifiers.ApplicationContext;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/**
 * Repository para operações com transações
 */
@Singleton
public class TransactionRepository {

    private static final String TAG = "TransactionRepository";
    private static final long MAX_OFX_BYTES = 5 * 1024 * 1024;

    private final Context context;
    private final ApiService apiService;
    private final TransactionDao transactionDao;
    private final PendingTransactionQueue pendingQueue;
    private final ExecutorService executorService;

    @Inject
    public TransactionRepository(
            @ApplicationContext Context context,
            ApiService apiService,
            TransactionDao transactionDao,
            PendingTransactionQueue pendingQueue) {
        this.context = context.getApplicationContext();
        this.apiService = apiService;
        this.transactionDao = transactionDao;
        this.pendingQueue = pendingQueue;
        this.executorService = Executors.newSingleThreadExecutor();
    }

    /**
     * Obtém todas as transações
     */
    public LiveData<List<Transaction>> getAllTransactions() {
        return transactionDao.getAllTransactions();
    }

    /**
     * Obtém transações por conta
     */
    public LiveData<List<Transaction>> getTransactionsByAccount(String accountId) {
        return transactionDao.getTransactionsByAccount(accountId);
    }

    /**
     * Obtém transação por ID
     */
    public LiveData<Transaction> getTransactionById(String transactionId) {
        return transactionDao.getTransactionById(transactionId);
    }

    /**
     * Obtém transações recentes (últimas 5)
     */
    public LiveData<List<Transaction>> getRecentTransactions() {
        return transactionDao.getRecentTransactions();
    }

    /** Lê o cache local fora da thread principal para o fallback offline. */
    public void getRecentTransactionsFromCache(@NonNull LocalTransactionsCallback callback) {
        executorService.execute(() -> callback.onLoaded(transactionDao.getRecentTransactionsSync()));
    }

    /**
     * Busca os lançamentos mais recentes exatamente como o widget do app web:
     * GET /api/transactions?limit=5&orderBy=created_at.
     */
    public void fetchRecentTransactions(int limit, @NonNull TransactionListCallback callback) {
        apiService.getRecentTransactions(limit, "created_at")
                .enqueue(new Callback<List<TransactionListItemDto>>() {
                    @Override
                    public void onResponse(@NonNull Call<List<TransactionListItemDto>> call,
                                           @NonNull Response<List<TransactionListItemDto>> response) {
                        if (response.isSuccessful()) {
                            callback.onSuccess(response.body() != null
                                    ? response.body()
                                    : java.util.Collections.emptyList());
                        } else {
                            callback.onError("Erro na API: " + response.message());
                        }
                    }

                    @Override
                    public void onFailure(@NonNull Call<List<TransactionListItemDto>> call,
                                          @NonNull Throwable error) {
                        Log.e(TAG, "Falha ao carregar transações recentes", error);
                        callback.onError(NetworkErrors.message(
                                error, "Não foi possível carregar as transações recentes."));
                    }
                });
    }

    /** Busca transações detalhadas usando os mesmos filtros aceitos pela API web. */
    public void fetchTransactions(
            @Nullable String accountIds,
            @Nullable String startDate,
            @Nullable String endDate,
            @Nullable String type,
            @Nullable String categoryId,
            @Nullable String reconciled,
            @Nullable String query,
            @NonNull TransactionListCallback callback) {
        Call<List<TransactionListItemDto>> call = apiService.getTransactions(
                accountIds, startDate, endDate, type, categoryId, reconciled, query);
        call.enqueue(new Callback<List<TransactionListItemDto>>() {
            @Override
            public void onResponse(@NonNull Call<List<TransactionListItemDto>> call,
                                   @NonNull Response<List<TransactionListItemDto>> response) {
                if (response.isSuccessful()) {
                    callback.onSuccess(response.body() != null ? response.body() : java.util.Collections.emptyList());
                } else {
                    callback.onError("Erro na API: " + response.message());
                }
            }

            @Override
            public void onFailure(@NonNull Call<List<TransactionListItemDto>> call,
                                  @NonNull Throwable error) {
                Log.e(TAG, "Falha ao carregar transações", error);
                callback.onError(NetworkErrors.message(
                        error, "Não foi possível carregar as transações. Tente novamente."));
            }
        });
    }

    /** Consulta saldo projetado das contas selecionadas no encerramento do período. */
    public void fetchBalancesAtDate(
            @NonNull String accountIds,
            @NonNull String date,
            @NonNull BalanceCallback callback) {
        Call<BalanceHistoryDto> call = apiService.getBalancesAtDate(accountIds, date);
        call.enqueue(new Callback<BalanceHistoryDto>() {
            @Override
            public void onResponse(@NonNull Call<BalanceHistoryDto> call,
                                   @NonNull Response<BalanceHistoryDto> response) {
                if (response.isSuccessful() && response.body() != null) {
                    callback.onSuccess(response.body());
                } else {
                    callback.onError("Erro ao consultar saldos: " + response.message());
                }
            }

            @Override
            public void onFailure(@NonNull Call<BalanceHistoryDto> call, @NonNull Throwable error) {
                Log.e(TAG, "Falha ao consultar saldos", error);
                callback.onError(NetworkErrors.message(
                        error, "Não foi possível consultar os saldos. Tente novamente."));
            }
        });
    }

    /** Salva primeiro no aparelho; o envio remoto ocorre em segundo plano. */
    public void createTransactionFromList(
            @NonNull TransactionWriteDto transaction,
            @NonNull RemoteActionCallback callback) {
        pendingQueue.enqueue(transaction, new PendingTransactionQueue.Callback() {
            @Override
            public void onSuccess() {
                callback.onSuccess();
            }

            @Override
            public void onError(@NonNull String error) {
                callback.onError(error);
            }
        });
    }

    @NonNull
    public LiveData<List<PendingTransaction>> getPendingTransactions() {
        return pendingQueue.observeAll();
    }

    public void discardPendingTransaction(@NonNull String id) {
        pendingQueue.discard(id);
    }

    public void retryPendingTransactions() {
        pendingQueue.retryAll();
    }

    public void requestPendingSync() {
        pendingQueue.requestSync();
    }

    public void createTransactionTransfer(
            @NonNull TransactionTransferRequestDto transfer,
            @NonNull RemoteActionCallback callback) {
        apiService.createTransactionTransfer(transfer).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call,
                                   @NonNull Response<ResponseBody> response) {
                if (response.isSuccessful()) {
                    ApiErrorUtils.closeBody(response.body());
                    callback.onSuccess();
                } else {
                    callback.onError(ApiErrorUtils.readError(response, "Não foi possível salvar a transferência"));
                }
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable error) {
                callback.onError(NetworkErrors.message(
                        error, "Não foi possível salvar o lançamento. Tente novamente."));
            }
        });
    }

    public void updateTransactionFromList(
            @NonNull String id,
            @NonNull TransactionWriteDto transaction,
            @NonNull RemoteActionCallback callback) {
        apiService.updateTransaction(id, transaction).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call,
                                   @NonNull Response<ResponseBody> response) {
                if (response.isSuccessful()) callback.onSuccess();
                else callback.onError("Não foi possível editar o lançamento: " + response.message());
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable error) {
                callback.onError(NetworkErrors.message(
                        error, "Não foi possível editar o lançamento. Tente novamente."));
            }
        });
    }

    public void setReconciled(
            @NonNull String transactionId, boolean reconciled,
            @NonNull RemoteActionCallback callback) {
        apiService.setTransactionReconciled(
                transactionId, new ReconciliationRequestDto(reconciled)).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call,
                                   @NonNull Response<ResponseBody> response) {
                if (response.isSuccessful()) {
                    ApiErrorUtils.closeBody(response.body());
                    callback.onSuccess();
                } else {
                    callback.onError(ApiErrorUtils.readError(response, "Não foi possível atualizar a conciliação"));
                }
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable error) {
                callback.onError(NetworkErrors.message(
                        error, "Não foi possível atualizar a conciliação. Tente novamente."));
            }
        });
    }

    public void deleteRemoteTransaction(
            @NonNull String id,
            @Nullable String scope,
            @NonNull RemoteActionCallback callback) {
        apiService.deleteTransaction(id, scope).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call,
                                   @NonNull Response<ResponseBody> response) {
                if (response.code() == 202) callback.onPendingApproval();
                else if (response.isSuccessful()) callback.onSuccess();
                else callback.onError("Não foi possível excluir o lançamento: " + response.message());
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable error) {
                callback.onError(NetworkErrors.message(
                        error, "Não foi possível excluir o lançamento. Tente novamente."));
            }
        });
    }

    /**
     * Sincroniza transações da API para o banco local
     */
    public void syncTransactions(@NonNull String accountId, @NonNull SyncCallback callback) {
        Log.d(TAG, "Sincronizando transações para conta: " + accountId);

        Call<List<TransactionListItemDto>> call = apiService.getTransactions(
                accountId, null, null, null, null, null, null);

        call.enqueue(new Callback<List<TransactionListItemDto>>() {
            @Override
            public void onResponse(@NonNull Call<List<TransactionListItemDto>> call,
                                 @NonNull Response<List<TransactionListItemDto>> response) {
                if (response.isSuccessful() && response.body() != null) {
                    List<TransactionListItemDto> transactionDtos = response.body();

                    // Converte DTOs para entidades e salva no banco
                    executorService.execute(() -> {
                        try {
                            for (TransactionListItemDto dto : transactionDtos) {
                                if (dto.id == null || dto.accountId == null) continue;
                                Transaction transaction = new Transaction(
                                    dto.id,
                                    dto.accountId,
                                    dto.getAmountValue(),
                                    dto.getDateMillis(),
                                    dto.getCategoryName(),
                                    dto.note != null ? dto.note : dto.description,
                                    dto.isIncome() ? "income" : "expense"
                                );
                                transactionDao.insert(transaction);
                            }

                            Log.d(TAG, "Transações sincronizadas: " + transactionDtos.size());
                            callback.onSuccess(transactionDtos.size());
                        } catch (Exception e) {
                            Log.e(TAG, "Erro ao salvar transações", e);
                            callback.onError("Erro ao salvar: " + e.getMessage());
                        }
                    });
                } else {
                    Log.d(TAG, "Erro na API: " + response.message());
                    callback.onError("Erro na API: " + response.message());
                }
            }

            @Override
            public void onFailure(@NonNull Call<List<TransactionListItemDto>> call, @NonNull Throwable t) {
                Log.e(TAG, "Falha na sincronização", t);
                callback.onError(NetworkErrors.message(
                        t, "Não foi possível carregar as transações. Tente novamente."));
            }
        });
    }

    /**
     * Cria nova transação
     */
    public void createTransaction(@NonNull TransactionDto transactionDto, @NonNull CreateCallback callback) {
        Log.d(TAG, "Criando transação: " + transactionDto.getAmount() + " - " + transactionDto.getCategory());

        Call<TransactionDto> call = apiService.createTransaction(transactionDto);

        call.enqueue(new Callback<TransactionDto>() {
            @Override
            public void onResponse(@NonNull Call<TransactionDto> call,
                                 @NonNull Response<TransactionDto> response) {
                if (response.isSuccessful() && response.body() != null) {
                    TransactionDto createdTransaction = response.body();

                    // Salva no banco local
                    executorService.execute(() -> {
                        try {
                            Transaction transaction = new Transaction(
                                createdTransaction.getId(),
                                createdTransaction.getAccountId(),
                                createdTransaction.getAmount(),
                                createdTransaction.getDate(),
                                createdTransaction.getCategory(),
                                createdTransaction.getNote(),
                                createdTransaction.getType()
                            );
                            transactionDao.insert(transaction);

                            Log.d(TAG, "Transação criada: " + createdTransaction.getId());
                            callback.onSuccess(createdTransaction);
                        } catch (Exception e) {
                            Log.e(TAG, "Erro ao salvar transação", e);
                            callback.onError("Erro ao salvar: " + e.getMessage());
                        }
                    });
                } else {
                    Log.d(TAG, "Erro ao criar: " + response.message());
                    callback.onError("Erro ao criar: " + response.message());
                }
            }

            @Override
            public void onFailure(@NonNull Call<TransactionDto> call, @NonNull Throwable t) {
                Log.e(TAG, "Falha na criação", t);
                callback.onError(NetworkErrors.message(
                        t, "Não foi possível carregar as transações. Tente novamente."));
            }
        });
    }

    /**
     * Importa arquivo OFX lendo o conteúdo via ContentResolver (nunca pelo path da URI).
     */
    public void importOfx(@NonNull Uri fileUri, @NonNull ImportCallback callback) {
        executorService.execute(() -> {
            File tempFile = null;
            try {
                tempFile = copyUriToCache(fileUri);
                RequestBody requestFile = RequestBody.create(
                        MediaType.parse("application/octet-stream"), tempFile);
                MultipartBody.Part body = MultipartBody.Part.createFormData(
                        "file", tempFile.getName(), requestFile);
                enqueueOfxImport(body, callback, tempFile);
            } catch (Exception e) {
                if (tempFile != null) tempFile.delete();
                Log.e(TAG, "Erro ao ler arquivo OFX", e);
                callback.onError("Não foi possível ler o arquivo OFX.");
            }
        });
    }

    private void enqueueOfxImport(
            @NonNull MultipartBody.Part body,
            @NonNull ImportCallback callback,
            @NonNull File tempFile) {
        apiService.importOfx(body).enqueue(new Callback<List<TransactionDto>>() {
            @Override
            public void onResponse(@NonNull Call<List<TransactionDto>> call,
                                   @NonNull Response<List<TransactionDto>> response) {
                tempFile.delete();
                if (response.isSuccessful() && response.body() != null) {
                    List<TransactionDto> importedTransactions = response.body();
                    executorService.execute(() -> {
                        try {
                            for (TransactionDto dto : importedTransactions) {
                                Transaction transaction = new Transaction(
                                    dto.getId(),
                                    dto.getAccountId(),
                                    dto.getAmount(),
                                    dto.getDate(),
                                    dto.getCategory(),
                                    dto.getNote(),
                                    dto.getType()
                                );
                                transactionDao.insert(transaction);
                            }
                            Log.d(TAG, "OFX importado com sucesso: "
                                    + importedTransactions.size() + " transações");
                            callback.onSuccess(importedTransactions.size());
                        } catch (Exception e) {
                            Log.e(TAG, "Erro ao salvar transações do OFX", e);
                            callback.onError("Erro ao salvar: " + e.getMessage());
                        }
                    });
                } else {
                    Log.d(TAG, "Erro na importação OFX: " + response.message());
                    callback.onError("Erro na importação: " + response.message());
                }
            }

            @Override
            public void onFailure(@NonNull Call<List<TransactionDto>> call, @NonNull Throwable t) {
                tempFile.delete();
                Log.e(TAG, "Falha na importação OFX", t);
                callback.onError(NetworkErrors.message(
                        t, "Não foi possível carregar as transações. Tente novamente."));
            }
        });
    }

    /** Copia o conteúdo da URI para um arquivo temporário no cache do app. */
    @NonNull
    private File copyUriToCache(@NonNull Uri uri) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        File cacheFile = new File(context.getCacheDir(),
                "ofx-upload-" + System.currentTimeMillis() + ".ofx");
        try (InputStream input = resolver.openInputStream(uri);
             OutputStream output = new FileOutputStream(cacheFile)) {
            if (input == null) throw new IOException("URI sem conteúdo acessível");
            byte[] buffer = new byte[8192];
            int count;
            long total = 0;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_OFX_BYTES) {
                    throw new IOException("Arquivo excede o limite de 5 MB");
                }
                output.write(buffer, 0, count);
            }
        }
        return cacheFile;
    }

    /**
     * Atualiza transação localmente
     */
    public void updateLocalTransaction(@NonNull Transaction transaction) {
        executorService.execute(() -> {
            try {
                transactionDao.update(transaction);
                Log.d(TAG, "Transação atualizada localmente: " + transaction.getId());
            } catch (Exception e) {
                Log.e(TAG, "Erro ao atualizar transação", e);
            }
        });
    }

    /**
     * Remove transação
     */
    public void deleteTransaction(@NonNull String transactionId, @NonNull DeleteCallback callback) {
        Log.d(TAG, "Removendo transação: " + transactionId);

        executorService.execute(() -> {
            try {
                transactionDao.deleteById(transactionId);
                Log.d(TAG, "Transação removida: " + transactionId);
                callback.onSuccess();
            } catch (Exception e) {
                Log.e(TAG, "Erro ao remover transação", e);
                callback.onError("Erro ao remover: " + e.getMessage());
            }
        });
    }

    /**
     * Obtém informações de debug
     */
    public String getDebugInfo() {
        return "TransactionRepository{" +
                "database=" + transactionDao +
                '}';
    }

    /**
     * Interfaces para callbacks
     */
    public interface SyncCallback {
        void onSuccess(int count);
        void onError(String error);
    }

    public interface TransactionListCallback {
        void onSuccess(List<TransactionListItemDto> transactions);
        void onError(String error);
    }

    public interface LocalTransactionsCallback {
        void onLoaded(List<Transaction> transactions);
    }

    public interface BalanceCallback {
        void onSuccess(BalanceHistoryDto balance);
        void onError(String error);
    }

    public interface RemoteActionCallback {
        void onSuccess();
        void onError(String error);
        default void onPendingApproval() { }
    }

    public interface CreateCallback {
        void onSuccess(TransactionDto transaction);
        void onError(String error);
    }

    public interface ImportCallback {
        void onSuccess(int count);
        void onError(String error);
    }

    public interface DeleteCallback {
        void onSuccess();
        void onError(String error);
    }
}
