use thiserror::Error;

#[derive(Debug, Error, Clone, PartialEq, Eq)]
pub enum LlmeError {
    #[error("Invalid argument: {0}")]
    InvalidArgument(String),
    #[error("Invalid or corrupted media file: {0}")]
    InvalidMedia(String),
    #[error("Unsupported track/container combination: {0}")]
    UnsupportedContainer(String),
    #[error("Operation cancelled by user")]
    Cancelled,
    #[error("Not enough storage space: {0}")]
    NotEnoughSpace(String),
    #[error("File I/O error: {0}")]
    IoError(String),
    #[error("Media engine error: {0}")]
    EngineError(String),
}
