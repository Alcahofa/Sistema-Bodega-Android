# Fase 1 — Identidad, bodega y permisos

## Alcance y estado

Este documento define la identidad compartida de productos y movimientos, la asociación de instalaciones con una bodega, el modelo de membresía y los límites de seguridad y concurrencia. Es el resultado de la Fase 1.

No se modificaron clases Android, SQLite, reglas ni configuración de Firebase o MQTT. La persistencia de los UUID y la outbox corresponden a la Fase 2; las fases 2 a 6 no comienzan con este documento.

## 1. Identificadores

### `productUuid`

- Generar un UUID aleatorio versión 4 en el dispositivo cuando se crea el producto.
- Conservar el mismo UUID en SQLite y reutilizarlo en todas las sincronizaciones y reintentos. Nunca generar uno nuevo al reintentar.
- Usarlo como clave remota: `bodegas/{bodegaId}/productos/{productUuid}`.
- Mantener `PRODUCTO.id_producto` como clave local y conservar sus relaciones SQLite. El UUID global no lo reemplaza.
- En la migración futura, asignar un UUID único a cada producto existente sin cambiar sus IDs, SKU, movimientos ni referencias.

Un producto creado independientemente en dos instalaciones tendrá dos UUID distintos, aunque coincida su SKU. No se fusionarán automáticamente: la futura incorporación de inventario preexistente a la bodega requerirá elegir una instalación inicial como origen o contar con un proceso explícito de conciliación.

### `movementUuid` y operaciones idempotentes

- Generar un UUID versión 4 al crear cada movimiento lógico, antes de enviarlo a Firebase.
- Persistirlo junto al movimiento/outbox y conservarlo en todos los reintentos. El nodo remoto será `bodegas/{bodegaId}/movimientos/{movementUuid}`.
- Si el servidor ya conoce ese UUID, el reintento debe recuperar el resultado original y no aplicar de nuevo la cantidad.
- Para altas, ediciones, desactivaciones y cambios de mínimo también se necesita un `operationUuid` de outbox. En movimientos puede utilizarse `movementUuid` como clave de idempotencia.

Los UUID no sustituyen SKU ni códigos de barras: estos conservan su función de identificación operativa local.

## 2. Asociación instalación, usuario y bodega

`bodegaId` será un identificador estable asignado por una persona administradora a través de un proceso confiable. Todas las instalaciones que compartan inventario recibirán ese mismo valor. No se derivará de `id_producto`, `id_usuario`, SKU ni de un valor elegido libremente en una pantalla.

El valor se guardará localmente como configuración de la instalación durante la Fase 2. Debe poder verificarse contra la membresía Firebase antes de sincronizar.

La app actual inicia sesión anónimamente. El Firebase UID identifica esa cuenta anónima, no necesariamente a una persona, y puede ser diferente en otro dispositivo o después de borrar/reinstalar la app. Para la evaluación:

1. La app muestra el UID autenticado para que se entregue al administrador por un canal controlado.
2. El administrador autoriza ese UID en la bodega por una herramienta privilegiada (por ejemplo, Firebase Console durante una configuración de prueba o un proceso administrativo con Admin SDK).
3. El cliente comprueba su membresía y solo entonces accede a la bodega.
4. Ninguna regla ni función cliente permite crear, reactivar, cambiar el rol o eliminar la membresía propia.

No se incluirán credenciales Admin SDK, claves privadas ni permisos administrativos en el APK. Si el UID anónimo se pierde, se registra el UID nuevo y se revoca el anterior. Para una evolución de uso real, se recomienda vincular la cuenta anónima a un proveedor de identidad o adoptar inicio de sesión persistente y un proceso de recuperación.

## 3. Estructura compartida

```text
bodegas/{bodegaId}/productos/{productUuid}
bodegas/{bodegaId}/movimientos/{movementUuid}
bodegas/{bodegaId}/miembros/{firebaseUid}
```

Los productos contendrán solo los campos necesarios para el inventario compartido: identidad, SKU, código de barras, nombre, descripción, categoría, unidad, stock, stock mínimo, estado activo y versión/fecha de actualización. Una desactivación se representa como `activo=false`; no se borra el producto ni su historial.

Los movimientos incluirán tipo, cantidad positiva, fecha, `productUuid`, UID actor, referencia al `movementUuid` y datos necesarios para verificar el cambio. Las operaciones deben ser idempotentes. El miembro contiene un rol, estado activo y metadatos mínimos; no se guardarán datos personales que no sean necesarios para autorizar.

## 4. Roles y permisos propuestos

| Rol | Consultar inventario e historial | Crear/editar/desactivar productos | Registrar entradas/salidas | Administrar miembros |
|---|---:|---:|---:|---:|
| `administrador` | Sí | Sí | Sí | Solo por proceso confiable de administración |
| `operador` | Sí | No, salvo decisión posterior | Sí, sujeto a validación compartida de stock | No |
| `lector` | Sí | No | No | No |

La membresía se administra por fuera del cliente normal. Un administrador de bodega puede solicitar un alta, pero su escritura se ejecutará en un servicio privilegiado o consola administrativa; no se dará al APK permiso de escritura sobre `miembros`.

## 5. Reglas Firebase requeridas (propuesta, no aplicada)

Las reglas futuras deben:

- Requerir `auth != null` y una membresía activa para la bodega indicada.
- Comprobar el rol requerido para cada operación.
- Validar tipos, campos permitidos, límites de cantidades, estados y claves UUID; impedir stock negativo y movimientos repetidos.
- Impedir que clientes creen o alteren membresías. Los cambios de miembros se realizan mediante Admin SDK/proceso confiable, que opera fuera de las reglas del cliente.
- Evitar campos sensibles y limitar la información almacenada en la rama de miembros.

### Límite de permisos de una transacción en la raíz

La solución inicial de evaluación considera una transacción RTDB en `bodegas/{bodegaId}` para cambiar stock y añadir el movimiento de forma condicional y conjunta. Una transacción en esa ubicación requiere permiso de lectura y escritura en la raíz de la bodega. Por tanto:

- Cada cliente que pueda ejecutar esa transacción puede leer el subárbol completo de esa bodega, incluidos productos, movimientos y los registros mínimos de miembros.
- RTDB hereda los permisos de nodos padres. Si se concede `.write` en la raíz, una regla `.write=false` en `miembros` no revoca ese permiso heredado.
- Las reglas tendrían que exigir que una escritura cliente conserve idéntico el subárbol `miembros`, además de validar que no se elimine la bodega, la estructura completa y los cambios permitidos. La administración privilegiada de miembros usaría Admin SDK y no ese flujo de cliente.
- Las reglas de RTDB no son un reemplazo apropiado para una lógica de negocio compleja que compare stock anterior, stock nuevo, movimientos, versión y rol. La transacción cliente y su validación deben probarse en emulador; no se deben relajar las reglas para hacerla funcionar.

En consecuencia, la transacción en raíz solo es aceptable como alternativa temporal de evaluación si todos los miembros autorizados pueden leer el inventario e historial completos y se acepta el alcance amplio de escritura, con validación estricta. Si se requiere aislamiento por rol o datos, administración de miembros protegida por el modelo de menor privilegio, o validación más fuerte, se debe usar Cloud Functions/backend como punto de escritura y dejar las reglas del cliente sin permiso directo de mutar inventario. No se publicará una plantilla de reglas sin probarla con los casos permitidos y denegados.

## 6. Concurrencia y resultado compartido

Para las operaciones compartidas, Firebase debe evaluar la operación contra el estado remoto vigente. La transacción:

1. Comprueba si ya existe el `operationUuid`/`movementUuid`; en caso afirmativo devuelve el resultado anterior sin volver a aplicar el cambio.
2. Lee la versión y el stock autoritativo actual.
3. Rechaza una salida que no pueda satisfacer el stock vigente.
4. Actualiza producto y movimiento en la misma transacción de raíz; incrementa la versión.
5. Para un cambio de stock mínimo, compara el estado bajo anterior y posterior como parte de esa misma operación.

Dos operaciones de productos diferentes también compiten por esa raíz. RTDB puede repetir callbacks de transacción al detectar cambios concurrentes; el callback debe ser determinista, sin efectos externos ni publicación MQTT. Una transacción exitosa debe preservar los nodos hermanos que no modifica. El tamaño completo de la bodega se lee/procesa y la contención crece con el número de operaciones.

La raíz es una opción inicial únicamente para una bodega de prueba pequeña y tráfico bajo. Migrar la aplicación de operaciones a Cloud Functions/backend cuando la contención o latencia afecten el uso, crezca el tamaño del nodo, se necesiten permisos más finos o la validación tenga que ejecutarse en código confiable. El backend debe mantener IDs idempotentes y verificar stock y membresía en el servidor.

## 7. Outbox y trabajo sin conexión (contrato para Fase 2)

Cada cambio local y su evento outbox se guardarán dentro de la misma transacción SQLite. No habrá llamadas de red dentro de esa transacción. Los estados acordados son:

- `PENDIENTE`: operación persistida localmente y a la espera de conexión o reintento.
- `EN_PROCESO`: un worker la está enviando; si se cierra el proceso, debe poder volver a `PENDIENTE`.
- `CONFIRMADA`: Firebase confirmó la operación o identificó el mismo UUID como ya aplicado.
- `RECHAZADA`: respuesta definitiva, como permisos insuficientes o stock compartido insuficiente. Se conserva con motivo y requiere mostrar/conciliar el conflicto; no se elimina silenciosamente.

Un error de conexión, timeout o indisponibilidad no es un rechazo: se conserva como pendiente con contador/fecha de reintento y espera progresiva. Offline, SQLite conserva la operación y la UI debe mostrar que el resultado es local/provisional y está pendiente de confirmación compartida. No se debe presentar una salida provisional como stock global confirmado.

Si Firebase rechaza una salida por conflicto, se conserva la solicitud rechazada para trazabilidad y se reconcilia el estado visible con el stock remoto. El movimiento rechazado no se presenta como movimiento confirmado. La política exacta de reversión o visualización del stock local proyectado se definirá al diseñar la migración de la Fase 2.

## 8. Alertas MQTT confiables

No publicar desde una transición calculada únicamente con stock local: una operación offline puede ser rechazada por el estado compartido y causar una alerta falsa. La transacción Firebase determina el cruce autoritativo con `stock <= mínimo`, tanto para movimiento como para creación/cambio del mínimo.

Para que la alerta no se pierda si el proceso termina después del commit remoto:

1. La transacción remota guarda junto con la operación aceptada el resultado del cruce y un `eventId` persistente (o referencia recuperable por el UUID idempotente).
2. Al confirmar o recuperar un reintento, el cliente guarda la publicación pendiente en su outbox local antes de cerrar la operación sincronizada.
3. El publicador, separado de `MqttActivity`, publica solo alertas confirmadas y luego marca el envío al recibir PUBACK.
4. Si hay caída después de PUBACK y antes de marcarlo localmente, se reintenta con el mismo `eventId`; los consumidores deduplican por ese ID. La garantía práctica es al menos una entrega, no exactamente una.

Si la app se desinstala o pierde sus datos locales, una cola solo en el dispositivo no puede garantizar la entrega MQTT. Para garantía independiente del cliente, el evento confirmado debe quedar en una cola/servicio backend que publique MQTT.

El tópico previsto es `sistema-bodega/{bodegaId}/alertas/stock-bajo`. El payload contiene solo `eventId`, `productUuid`, stock actual, stock mínimo, fecha y `bodegaId`. No se publican nombres de usuarios ni datos reales en `test.mosquitto.org`.

Política de cruce:

- Stock bajo equivale a `stock_actual <= stock_minimo`; mínimo cero y stock cero generan estado bajo.
- Crear bajo genera evento inicial una vez confirmada la creación compartida.
- Comparar estado anterior y posterior para entradas, salidas y cambios de mínimo. Crear alerta solo al pasar de normal a bajo.
- Mientras permanezca bajo no se generan eventos adicionales. Volver a estar sobre el mínimo rearma el siguiente cruce.
- Un reintento reutiliza el mismo `eventId`; no genera otro.

Para publicaciones demoradas, se debe decidir en la Fase 5 si enviar una alerta de transición aunque el stock ya se haya recuperado o suprimirla como obsoleta después de revisar el estado compartido. En ambos casos el resultado debe quedar registrado; no se debe descartar silenciosamente un evento pendiente.

## 9. Pruebas antes de pasar de fase

La Fase 1 es un documento de diseño; no tiene pruebas de ejecución de la app. Antes de aprobar el esquema/implementación de fases siguientes, el plan de verificación es:

1. Probar UUID de producto y movimiento únicos, estables tras reintentos, y conservar IDs SQLite.
2. En Firebase Emulator, denegar lectura/escritura a UID no miembro y permitir acceso según rol al UID miembro.
3. Intentar autoalta, cambio de rol, reactivación y modificación de miembros desde una escritura a raíz; todas deben rechazarse.
4. Probar transacciones concurrentes del mismo producto: dos salidas incompatibles no pueden dejar stock negativo; el mismo `movementUuid` no duplica movimiento.
5. Probar operaciones offline, cierre/reapertura, reintento y rechazo visible por conflicto.
6. Probar alerta inicial, cruce por cantidad y por cambio mínimo, no repetición mientras bajo, rearme sobre mínimo y recuperación tras cierre entre commit y MQTT.
7. Confirmar que un mensaje repetido con `eventId` sea deduplicable y que no se usen datos sensibles en el broker público.

Ninguna de estas pruebas se ejecutó como parte de esta fase. No se ejecutaron Gradle, migraciones, conexiones Firebase/MQTT ni pruebas instrumentadas.

## 10. Decisiones aún pendientes

- Si todos los miembros pueden leer historial y todos los datos de la bodega, condición necesaria para la transacción cliente en la raíz.
- Si se acepta el modelo temporal de escritura amplia con validadores estrictos para la evaluación, o se exige desde el inicio Cloud Functions/backend.
- Cómo provisionar UIDs anónimos durante la evaluación y qué canal administrativo se usará; para uso real, proveedor de autenticación persistente.
- Qué instalación será origen al importar los productos existentes y cómo resolver SKU repetidos entre instalaciones.
- Cómo representar en UI el stock local proyectado frente al último stock compartido confirmado y los movimientos rechazados.
- Si alertas confirmadas pero demoradas se publican aunque el producto ya se haya recuperado o se suprimen como obsoletas.
- Si se requiere garantía de alertas tras desinstalación/cambio de dispositivo; de ser así, el publicador debe vivir en backend.

## Revisión de arquitectura y QA

La revisión de arquitectura y QA fue independiente y de solo lectura. Ambas identificaron como riesgos centrales el acceso amplio que exige la transacción en raíz, la identidad por instalación de Auth anónimo, la necesidad de reutilizar UUID en reintentos y la diferencia entre operaciones locales pendientes y cambios compartidos confirmados. No se ejecutaron pruebas técnicas en esta revisión.
