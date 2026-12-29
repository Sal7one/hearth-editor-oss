package dev.hearth.core.data

class DataException(val error: DataError) : IllegalStateException(error.message)
