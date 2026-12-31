package dev.owlwatch.dependencies.application;

import java.util.*;
import java.util.stream.*;

/**
 * Catálogo fixo de páginas oficiais de status que publicam {@code /api/v2/summary.json}. É fixo de
 * propósito: aceitar qualquer endereço abriria um novo caminho de SSRF.
 */
public record Provider(String id, String name, String category, String page) {
    public static final List<Provider> ALL =
            List.of(
                    new Provider(
                            "cloudflare",
                            "Cloudflare",
                            "Infraestrutura",
                            "https://www.cloudflarestatus.com"),
                    new Provider(
                            "digitalocean",
                            "DigitalOcean",
                            "Infraestrutura",
                            "https://status.digitalocean.com"),
                    new Provider(
                            "hostinger",
                            "Hostinger",
                            "Infraestrutura",
                            "https://statuspage.hostinger.com"),
                    new Provider(
                            "mongodb",
                            "MongoDB Atlas",
                            "Infraestrutura",
                            "https://status.mongodb.com"),
                    new Provider(
                            "netlify",
                            "Netlify",
                            "Infraestrutura",
                            "https://www.netlifystatus.com"),
                    new Provider("render", "Render", "Infraestrutura", "https://status.render.com"),
                    new Provider(
                            "supabase",
                            "Supabase",
                            "Infraestrutura",
                            "https://status.supabase.com"),
                    new Provider(
                            "vercel", "Vercel", "Infraestrutura", "https://www.vercel-status.com"),
                    new Provider("asaas", "Asaas", "Pagamentos e loja", "https://status.asaas.com"),
                    new Provider(
                            "mercadopago",
                            "Mercado Pago",
                            "Pagamentos e loja",
                            "https://status.mercadopago.com"),
                    new Provider(
                            "nuvemshop",
                            "Nuvemshop",
                            "Pagamentos e loja",
                            "https://status.nuvemshop.com.br"),
                    new Provider(
                            "pagarme", "Pagar.me", "Pagamentos e loja", "https://status.pagar.me"),
                    new Provider(
                            "shopify",
                            "Shopify",
                            "Pagamentos e loja",
                            "https://www.shopifystatus.com"),
                    new Provider("vtex", "VTEX", "Pagamentos e loja", "https://status.vtex.com"),
                    new Provider(
                            "atlassian",
                            "Atlassian",
                            "Desenvolvimento",
                            "https://status.atlassian.com"),
                    new Provider(
                            "bitbucket",
                            "Bitbucket",
                            "Desenvolvimento",
                            "https://bitbucket.status.atlassian.com"),
                    new Provider(
                            "claude", "Claude", "Desenvolvimento", "https://status.claude.com"),
                    new Provider(
                            "cloudinary",
                            "Cloudinary",
                            "Desenvolvimento",
                            "https://status.cloudinary.com"),
                    new Provider("figma", "Figma", "Desenvolvimento", "https://status.figma.com"),
                    new Provider(
                            "github", "GitHub", "Desenvolvimento", "https://www.githubstatus.com"),
                    new Provider("linear", "Linear", "Desenvolvimento", "https://linearstatus.com"),
                    new Provider("npm", "npm", "Desenvolvimento", "https://status.npmjs.org"),
                    new Provider(
                            "openai", "OpenAI", "Desenvolvimento", "https://status.openai.com"),
                    new Provider(
                            "twilio",
                            "Twilio e SendGrid",
                            "Desenvolvimento",
                            "https://status.twilio.com"),
                    new Provider(
                            "discord",
                            "Discord",
                            "Comunicação e lazer",
                            "https://discordstatus.com"),
                    new Provider(
                            "dropbox",
                            "Dropbox",
                            "Comunicação e lazer",
                            "https://status.dropbox.com"),
                    new Provider(
                            "epicgames",
                            "Epic Games",
                            "Comunicação e lazer",
                            "https://status.epicgames.com"),
                    new Provider(
                            "notion",
                            "Notion",
                            "Comunicação e lazer",
                            "https://www.notion-status.com"),
                    new Provider(
                            "reddit",
                            "Reddit",
                            "Comunicação e lazer",
                            "https://www.redditstatus.com"),
                    new Provider(
                            "twitch", "Twitch", "Comunicação e lazer", "https://status.twitch.com"),
                    new Provider(
                            "zoom", "Zoom", "Comunicação e lazer", "https://www.zoomstatus.com"));

    private static final Map<String, Provider> BY_ID =
            ALL.stream().collect(Collectors.toMap(Provider::id, p -> p));

    public static Optional<Provider> find(String id) {
        return Optional.ofNullable(BY_ID.get(id));
    }
}
