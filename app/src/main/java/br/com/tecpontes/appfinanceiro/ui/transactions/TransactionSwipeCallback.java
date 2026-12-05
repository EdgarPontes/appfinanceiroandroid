package br.com.tecpontes.appfinanceiro.ui.transactions;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;
import br.com.tecpontes.appfinanceiro.R;
import br.com.tecpontes.appfinanceiro.model.TransactionListItemDto;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** Arrastar para a direita concilia (ou desfaz); arrastar para a esquerda clona. */
public class TransactionSwipeCallback extends ItemTouchHelper.SimpleCallback {

    public interface Listener {
        boolean canReconcile(@NonNull TransactionListItemDto item);
        boolean canClone(@NonNull TransactionListItemDto item);
        void onReconcile(@NonNull TransactionListItemDto item);
        void onClone(@NonNull TransactionListItemDto item);
    }

    private final TransactionsAdapter adapter;
    private final Listener listener;
    private final Paint backgroundPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float padding;
    /**
     * Views cujo swipe foi concluído mas continuam na lista. O ItemTouchHelper mantém a
     * animação de saída ativa e reaplica a translação a cada frame; estas views precisam
     * ser mantidas na posição original.
     */
    private final Set<View> restoredItems =
            Collections.newSetFromMap(new WeakHashMap<View, Boolean>());

    private TransactionSwipeCallback(@NonNull RecyclerView recyclerView,
                                     @NonNull TransactionsAdapter adapter,
                                     @NonNull Listener listener) {
        super(0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
        this.adapter = adapter;
        this.listener = listener;
        float density = recyclerView.getResources().getDisplayMetrics().density;
        this.padding = 20 * density;
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(14 * density);
        textPaint.setFakeBoldText(true);
    }

    public static void attach(@NonNull RecyclerView recyclerView,
                              @NonNull TransactionsAdapter adapter,
                              @NonNull Listener listener) {
        new ItemTouchHelper(new TransactionSwipeCallback(recyclerView, adapter, listener))
                .attachToRecyclerView(recyclerView);
    }

    @Override
    public int getSwipeDirs(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
        TransactionListItemDto item = adapter.getItem(viewHolder.getBindingAdapterPosition());
        if (item == null) return 0;
        int directions = 0;
        if (listener.canReconcile(item)) directions |= ItemTouchHelper.RIGHT;
        if (listener.canClone(item)) directions |= ItemTouchHelper.LEFT;
        return directions;
    }

    @Override
    public boolean onMove(@NonNull RecyclerView recyclerView,
                          @NonNull RecyclerView.ViewHolder viewHolder,
                          @NonNull RecyclerView.ViewHolder target) {
        return false;
    }

    @Override
    public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
        int position = viewHolder.getBindingAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return;
        TransactionListItemDto item = adapter.getItem(position);
        // Em um swipe concluído o ItemTouchHelper desloca a linha para fora da tela e
        // espera que ela seja removida. Como o lançamento continua na lista, é preciso
        // devolvê-lo à posição original e impedir que a animação o desloque novamente.
        restoredItems.add(viewHolder.itemView);
        viewHolder.itemView.setTranslationX(0f);
        viewHolder.itemView.setTranslationY(0f);
        adapter.notifyItemChanged(position);
        if (item == null) return;
        if (direction == ItemTouchHelper.RIGHT) {
            listener.onReconcile(item);
        } else {
            listener.onClone(item);
        }
    }

    @Override
    public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
        super.onSelectedChanged(viewHolder, actionState);
        // Um novo gesto reaproveita a view; a supressão vale só até ele começar.
        if (viewHolder != null) restoredItems.remove(viewHolder.itemView);
    }

    @Override
    public void clearView(@NonNull RecyclerView recyclerView,
                          @NonNull RecyclerView.ViewHolder viewHolder) {
        super.clearView(recyclerView, viewHolder);
        restoredItems.remove(viewHolder.itemView);
        viewHolder.itemView.setTranslationX(0f);
        viewHolder.itemView.setTranslationY(0f);
        viewHolder.itemView.invalidate();
        recyclerView.postInvalidateOnAnimation();
    }

    @Override
    public void onChildDraw(@NonNull Canvas canvas, @NonNull RecyclerView recyclerView,
                            @NonNull RecyclerView.ViewHolder viewHolder,
                            float dX, float dY, int actionState, boolean isCurrentlyActive) {
        // Depois do swipe concluído o ItemTouchHelper continua chamando onChildDraw com a
        // translação final (fora da tela) mesmo sem a linha sair da lista. Reaplicá-la
        // esvazia a linha; por isso a view é mantida no lugar.
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && !isCurrentlyActive
                && restoredItems.contains(viewHolder.itemView)) {
            viewHolder.itemView.setTranslationX(0f);
            viewHolder.itemView.setTranslationY(0f);
            return;
        }
        // The label belongs to the finger-driven gesture, not the recovery animation.
        // Drawing it while ItemTouchHelper settles the row can leave stale pixels behind.
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && isCurrentlyActive && dX != 0f) {
            View itemView = viewHolder.itemView;
            TransactionListItemDto item = adapter.getItem(viewHolder.getBindingAdapterPosition());
            boolean reconcile = dX > 0;
            float left = reconcile ? itemView.getLeft() : itemView.getRight() + dX;
            float right = reconcile ? itemView.getLeft() + dX : itemView.getRight();

            backgroundPaint.setColor(ContextCompat.getColor(recyclerView.getContext(),
                    reconcile ? R.color.money_positive : R.color.brand_primary));
            canvas.drawRect(left, itemView.getTop(), right, itemView.getBottom(), backgroundPaint);

            String label = reconcile
                    ? (item != null && item.isReconciled() ? "Desfazer conciliação" : "Conciliar")
                    : "Clonar";
            float textWidth = textPaint.measureText(label);
            float x = reconcile ? left + padding : right - padding - textWidth;
            float y = itemView.getTop() + itemView.getHeight() / 2f
                    - (textPaint.descent() + textPaint.ascent()) / 2f;
            canvas.drawText(label, x, y, textPaint);
        }
        super.onChildDraw(canvas, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
    }
}
