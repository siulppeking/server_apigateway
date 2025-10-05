package pe.mil.fap.setups;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.OrderedGatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.util.Base64;

@Slf4j
@Component
public class AuthenticationFiltering extends AbstractGatewayFilterFactory<AuthenticationFiltering.Config> {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public AuthenticationFiltering() {
        super(Config.class);
    }

    @Override
    public GatewayFilter apply(Config config) {

        return new OrderedGatewayFilter((exchange, chain) -> {

            String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);

            if (!StringUtils.hasText(authHeader) || !authHeader.startsWith("Bearer ")) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing or invalid Authorization header");
            }

            String token = authHeader.substring(7);

            try {
                // 1️⃣ Decodificar el JWT
                String[] parts = token.split("\\.");
                if (parts.length != 3) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid JWT format");
                }

                String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]));
                JsonNode payload = objectMapper.readTree(payloadJson);

                log.info("JWT Payload: {}", payload);

                // 2️⃣ Extraer sub (ID del usuario)
                String userId = payload.has("sub") ? payload.get("sub").asText() : null;
                if (!StringUtils.hasText(userId)) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User ID (sub) missing in token");
                }

                // 3️⃣ Validar rol
                boolean hasRole = false;
                if (payload.has("realm_access") && payload.get("realm_access").has("roles")) {
                    for (JsonNode role : payload.get("realm_access").get("roles")) {
                        if ("cliente_consulta".equalsIgnoreCase(role.asText())) {
                            hasRole = true;
                            break;
                        }
                    }
                }

                if (!hasRole) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Role 'cliente_consulta' missing");
                }

                // 4️⃣ Inyectar el userId como header
                var mutatedRequest = exchange.getRequest().mutate()
                        .header("X-User-Id", userId)
                        .build();

                var mutatedExchange = exchange.mutate()
                        .request(mutatedRequest)
                        .build();

                log.info("User authenticated: {} with role cliente_consulta", userId);

                return chain.filter(mutatedExchange);

            } catch (Exception e) {
                log.error("Error decoding JWT: {}", e.getMessage());
                return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));
            }

        }, 1);
    }

    public static class Config {
    }
}
