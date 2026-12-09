package com.example.sqlite;

import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.Query;
import com.google.firebase.database.ServerValue;
import com.google.firebase.database.ValueEventListener;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Demo de Realtime Database separada del almacenamiento de inventario SQLite. */
public class FirebaseRecordsActivity extends AppCompatActivity {
    private static final String DATABASE_URL =
            "https://sistema-bodega-android-default-rtdb.firebaseio.com/";
    private static final int MAX_RECORDS = 100;

    private FirebaseAuth auth;
    private FirebaseDatabase database;
    private DatabaseReference recordsReference;
    private DatabaseReference connectionReference;
    private ValueEventListener connectionListener;
    private EditText titleInput;
    private EditText detailInput;
    private TextView status;
    private android.view.View sendButton;
    private android.view.View loadButton;
    private android.view.View retryButton;
    private boolean firebaseConnected;
    private boolean writeInProgress;
    private boolean readInProgress;
    private final ArrayList<String> rows = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SessionStore session = new SessionStore(this);
        if (!session.active()) {
            finish();
            return;
        }

        setContentView(R.layout.activity_firebase_records);
        titleInput = findViewById(R.id.etFirebaseTitle);
        detailInput = findViewById(R.id.etFirebaseDetail);
        status = findViewById(R.id.tvFirebaseStatus);
        sendButton = findViewById(R.id.btnFirebaseSend);
        loadButton = findViewById(R.id.btnFirebaseLoad);
        retryButton = findViewById(R.id.btnFirebaseRetry);
        ListView list = findViewById(R.id.listFirebaseRecords);
        adapter = new ArrayAdapter<>(this, R.layout.item_list_row, rows);
        list.setAdapter(adapter);

        sendButton.setEnabled(false);
        loadButton.setEnabled(false);
        sendButton.setOnClickListener(v -> sendRecord());
        loadButton.setOnClickListener(v -> loadRecords());
        retryButton.setOnClickListener(v -> connectFirebase());
        connectFirebase();
    }

    private void connectFirebase() {
        retryButton.setVisibility(android.view.View.GONE);
        sendButton.setEnabled(false);
        loadButton.setEnabled(false);
        status.setText("Conectando sesión segura de Firebase…");
        auth = FirebaseAuth.getInstance();
        if (auth.getCurrentUser() != null) {
            useUser(auth.getCurrentUser().getUid());
            return;
        }
        auth.signInAnonymously()
                .addOnSuccessListener(result -> {
                    if (result.getUser() == null) {
                        showConnectionError("Firebase no devolvió una sesión válida.");
                        return;
                    }
                    useUser(result.getUser().getUid());
                })
                .addOnFailureListener(error -> showConnectionError(
                        "No se pudo iniciar sesión en Firebase. Revisa conexión y Authentication."));
    }

    private void useUser(String uid) {
        if (connectionReference != null && connectionListener != null) {
            connectionReference.removeEventListener(connectionListener);
        }
        database = FirebaseDatabase.getInstance(DATABASE_URL);
        recordsReference = database
                .getReference("unidad_iii")
                .child("usuarios")
                .child(uid)
                .child("registros");
        connectionReference = database.getReference(".info/connected");
        connectionListener = new ValueEventListener() {
            @Override public void onDataChange(DataSnapshot snapshot) {
                firebaseConnected = Boolean.TRUE.equals(snapshot.getValue(Boolean.class));
                if (firebaseConnected) {
                    status.setText("Conexión Firebase lista. Tus registros se guardan en tu espacio privado.");
                } else {
                    status.setText("Firebase está sin conexión. Revisa la red antes de enviar o consultar.");
                }
                updateButtons();
            }

            @Override public void onCancelled(DatabaseError error) {
                firebaseConnected = false;
                status.setText("No se pudo comprobar la conexión con Firebase.");
                updateButtons();
            }
        };
        connectionReference.addValueEventListener(connectionListener);
    }

    private void sendRecord() {
        String title = titleInput.getText().toString().trim();
        String detail = detailInput.getText().toString().trim();
        if (title.isEmpty() || detail.isEmpty()) {
            toast("Completa el título y el detalle.");
            return;
        }
        if (recordsReference == null || !firebaseConnected) {
            showConnectionError("No hay conexión Firebase disponible. Comprueba la red y reintenta.");
            return;
        }

        Map<String, Object> record = new HashMap<>();
        record.put("titulo", title);
        record.put("detalle", detail);
        record.put("creadoEn", ServerValue.TIMESTAMP);

        writeInProgress = true;
        updateButtons();
        recordsReference.push().setValue(record)
                .addOnSuccessListener(unused -> {
                    titleInput.setText("");
                    detailInput.setText("");
                    status.setText("Registro guardado en Firebase.");
                    writeInProgress = false;
                    updateButtons();
                    toast("Registro enviado.");
                })
                .addOnFailureListener(error -> {
                    writeInProgress = false;
                    updateButtons();
                    showConnectionError("No se pudo guardar. Verifica la conexión y las reglas de Realtime Database.");
                });
    }

    private void loadRecords() {
        if (recordsReference == null || !firebaseConnected) {
            showConnectionError("No hay conexión Firebase disponible. Comprueba la red y reintenta.");
            return;
        }
        readInProgress = true;
        updateButtons();
        status.setText("Consultando registros…");
        Query query = recordsReference.orderByChild("creadoEn").limitToLast(MAX_RECORDS);
        query.addListenerForSingleValueEvent(new ValueEventListener() {
            @Override public void onDataChange(DataSnapshot snapshot) {
                rows.clear();
                for (DataSnapshot child : snapshot.getChildren()) {
                    String title = child.child("titulo").getValue(String.class);
                    String detail = child.child("detalle").getValue(String.class);
                    Object timestampValue = child.child("creadoEn").getValue();
                    String timestamp = "Fecha pendiente";
                    if (timestampValue instanceof Number) {
                        timestamp = DateFormat.getDateTimeInstance(DateFormat.SHORT,
                                DateFormat.SHORT, Locale.getDefault())
                                .format(new Date(((Number) timestampValue).longValue()));
                    }
                    rows.add((title == null ? "Registro" : title) + "\n" +
                            (detail == null ? "" : detail) + "\n" + timestamp);
                }
                adapter.notifyDataSetChanged();
                status.setText("Registros cargados: " + rows.size());
                readInProgress = false;
                updateButtons();
            }

            @Override public void onCancelled(DatabaseError error) {
                readInProgress = false;
                updateButtons();
                showConnectionError("No se pudo consultar. Verifica la conexión y las reglas de Realtime Database.");
            }
        });
    }

    private void showConnectionError(String message) {
        status.setText(message);
        retryButton.setVisibility(android.view.View.VISIBLE);
        updateButtons();
        toast(message);
    }

    private void updateButtons() {
        boolean ready = recordsReference != null && firebaseConnected;
        sendButton.setEnabled(ready && !writeInProgress);
        loadButton.setEnabled(ready && !readInProgress);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override protected void onDestroy() {
        if (connectionReference != null && connectionListener != null) {
            connectionReference.removeEventListener(connectionListener);
        }
        super.onDestroy();
    }
}
