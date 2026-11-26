package app.paceon.core.network

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkModule {
    @Binds
    abstract fun sessionProvider(store: TokenStore): SessionProvider

    companion object {
        @Provides
        @Singleton
        fun api(store: TokenStore): PaceonApi = paceonApi(paceonClient(store.authTokens))
    }
}
