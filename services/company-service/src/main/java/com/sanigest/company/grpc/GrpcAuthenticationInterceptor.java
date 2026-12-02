package com.sanigest.company.grpc;

import io.grpc.*;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ErrorMapper;
import com.sanigest.errors.ServiceException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

@Component
public class GrpcAuthenticationInterceptor implements ServerInterceptor {
    static final Context.Key<String> SUBJECT = Context.key("authenticated-subject");
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private final JwtDecoder decoder;
    public GrpcAuthenticationInterceptor(JwtDecoder decoder) { this.decoder = decoder; }

    @Override public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        String header = headers.get(AUTHORIZATION);
        if (header == null || !header.startsWith("Bearer ") || header.substring(7).isBlank()) return reject(call);
        try {
            var jwt = decoder.decode(header.substring(7));
            if (jwt.getSubject() == null || jwt.getSubject().isBlank()) return reject(call);
            return Contexts.interceptCall(Context.current().withValue(SUBJECT, jwt.getSubject()), call, headers, next);
        } catch (JwtException | IllegalArgumentException e) { return reject(call); }
    }
    private static <ReqT, RespT> ServerCall.Listener<ReqT> reject(ServerCall<ReqT, RespT> call) {
        call.close(ErrorMapper.toGrpc(new ServiceException(ErrorCode.UNAUTHENTICATED, "Se requiere autenticación")).getStatus(), new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
