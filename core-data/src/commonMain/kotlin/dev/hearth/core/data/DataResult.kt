package dev.hearth.core.data

sealed interface DataResult<out T> {
    data class Success<T>(val value: T) : DataResult<T>

    data class Failure(val error: DataError) : DataResult<Nothing>
}

fun <T> DataResult<T>.getOrThrow(): T =
    when (this) {
        is DataResult.Success -> value
        is DataResult.Failure -> throw DataException(error)
    }
