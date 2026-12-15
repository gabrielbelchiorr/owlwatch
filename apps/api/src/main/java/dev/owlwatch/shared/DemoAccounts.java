package dev.owlwatch.shared;

import java.util.Set;
import java.util.UUID;

/**
 * Identidades fixas do adaptador de demonstração. Centralizadas para que filtro de sessão,
 * recuperação de acesso e API usem a mesma definição (antes o UUID estava repetido em quatro
 * lugares, inclusive no frontend).
 */
public final class DemoAccounts {
    private DemoAccounts() {}

    public static final UUID ORGANIZATION = UUID.fromString("00000000-0000-4000-8000-000000000101");
    /** Visitante anônimo da demo: somente leitura, imposto no servidor. */
    public static final UUID GUEST = UUID.fromString("00000000-0000-4000-8000-000000000102");
    /** Dono técnico dos dados da demo; nunca faz login. */
    public static final UUID OWNER = UUID.fromString("00000000-0000-4000-8000-000000000103");

    public static boolean readOnly(UUID user) {
        return GUEST.equals(user);
    }

    public static boolean reserved(UUID user) {
        return Set.of(GUEST, OWNER).contains(user);
    }
}
