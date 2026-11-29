# FriendBounty

Plugin de recompensas por objetos para **Paper 26.3**, compilado automáticamente por GitHub Actions.

## Requisitos
- Servidor Paper 26.3.
- Java 25 en el servidor.
- GitHub para compilar (no necesitas instalar Java, Gradle o Maven en tu PC).

## Compilar con GitHub
1. Crea un repositorio vacío en GitHub llamado `FriendBounty`.
2. Sube todos los archivos y carpetas de este proyecto a la raíz del repositorio.
3. Abre la pestaña **Actions** y habilita los workflows si GitHub lo solicita.
4. Cada push ejecutará `Build FriendBounty`.
5. Entra en la ejecución terminada y descarga el artefacto `FriendBounty-...`.
6. Dentro encontrarás `FriendBounty-1.0.0.jar`. Colócalo en `plugins/` y reinicia Paper.

## Comandos
- `/bounty add <jugador>` — publica el objeto completo de tu mano principal como recompensa.
- `/bounty remove <jugador>` — retira tu recompensa de ese objetivo.
- `/bounty list` — lista recompensas activas.
- `/bounty check <jugador>` — consulta una recompensa.
- `/bounty claim` — recoge recompensas pendientes.
- `/bounty reload` — recarga config (admin).
- `/bounty admin remove <jugador>` — elimina una recompensa (admin).

## Reglas
- Un creador solo puede tener una recompensa activa.
- Un objetivo solo puede tener una recompensa activa.
- Duración máxima absoluta: 48 horas.
- El stack completo de la mano principal queda reservado como recompensa.
- Solo una eliminación atribuida directamente a otro jugador entrega la recompensa.
- El creador no puede cobrar su propia recompensa.
- Si el creador está desconectado cuando debe recibir un objeto, queda pendiente para `/bounty claim`.
- Si el inventario del ganador está lleno, por defecto el sobrante cae a sus pies.

## Datos
Las recompensas y entregas pendientes se guardan en `plugins/FriendBounty/data.yml`. Haz copias de seguridad regulares.

## Importante
Este es un proyecto inicial funcional, no una garantía de que cubra todas las reglas especiales de tu servidor. Pruébalo primero en un servidor de pruebas y revisa la consola tras instalarlo.
