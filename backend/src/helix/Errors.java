package helix;

class ApiException extends RuntimeException {
    final int status;
    ApiException(int status, String message) { super(message); this.status = status; }
    ApiException(int status, String message, Throwable cause) { super(message, cause); this.status = status; }
}

final class InvalidInputException extends ApiException {
    InvalidInputException(String message) { super(400, message); }
}

final class AuthenticationException extends ApiException {
    AuthenticationException(String message) { super(401, message); }
}

final class AccessDeniedException extends ApiException {
    AccessDeniedException() { super(403, "You do not have access to this resource."); }
}

final class MissingRecordException extends ApiException {
    MissingRecordException(String name) { super(404, name + " was not found."); }
}

final class CapacityExceededException extends ApiException {
    CapacityExceededException() { super(409, "Storage capacity reached."); }
}

final class DataFileException extends ApiException {
    DataFileException(Throwable cause) { super(500, "Could not save or load application data.", cause); }
}

class AIServiceException extends ApiException {
    AIServiceException(String message) { super(503, message); }
}

final class ProviderTimeoutException extends AIServiceException {
    ProviderTimeoutException(String message) { super(message); }
}

final class UnsupportedFileException extends ApiException {
    UnsupportedFileException(String message) { super(415, message); }
}

final class ExtractionException extends ApiException {
    ExtractionException() { super(400, "The document could not be read."); }
}
