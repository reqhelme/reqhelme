package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.ReqHelmeClient;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

import java.util.Map;

/**
 * Registers one {@code ReqHelmeClient} bean per {@code reqhelme.clients.<name>}, named after the
 * client, so it can be injected with {@code @Qualifier("<name>")}. The beans are not default
 * candidates: injecting {@code ReqHelmeClient} by type alone never becomes ambiguous because of
 * them. A bean the application already defines with the same name is never replaced.
 */
public final class NamedClientRegistrar implements BeanDefinitionRegistryPostProcessor, EnvironmentAware {

    private static final System.Logger LOG = System.getLogger(NamedClientRegistrar.class.getName());

    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) {
        if (!(registry instanceof BeanFactory beanFactory)) {
            return;
        }
        Map<String, ReqHelmeProperties.Client> clients = Binder.get(environment)
                .bind("reqhelme.clients", Bindable.mapOf(String.class, ReqHelmeProperties.Client.class))
                .orElse(Map.of());
        for (String name : clients.keySet()) {
            if (registry.containsBeanDefinition(name)) {
                LOG.log(System.Logger.Level.INFO, "Bean ''{0}'' already exists; reqhelme.clients.{0} is available "
                        + "through ReqHelmeClients only", name);
                continue;
            }
            RootBeanDefinition definition = new RootBeanDefinition(ReqHelmeClient.class);
            definition.setInstanceSupplier(() -> beanFactory.getBean(ReqHelmeClients.class).get(name));
            definition.setDefaultCandidate(false);
            definition.setDestroyMethodName(null);
            registry.registerBeanDefinition(name, definition);
        }
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
    }
}
