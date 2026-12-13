package de.stockify.catalog;

import de.stockify.auth.AccountContext;
import de.stockify.auth.TokenAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.UriInfo;
import java.util.List;
import org.jboss.resteasy.reactive.RestResponse;

import static de.stockify.catalog.ReferenceCatalog.*;

@TokenAccess(TokenAccess.Area.CATALOG)
@Path("/api/v1/catalog")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ReferenceResource {
    @Inject ReferenceCatalog catalog;
    @Inject AccountContext account;
    @Context UriInfo uri;

    private <T extends Named> RestResponse<T> create(Table<T> type, T input) {
        account.requireAdmin();
        var result = catalog.save(type, null, input);
        var location = uri.getAbsolutePathBuilder().path(result.code()).build();
        return RestResponse.ResponseBuilder.<T>created(location).entity(result).build();
    }

    private <T extends Named> T replace(Table<T> type, String code, T input) {
        account.requireAdmin();
        return catalog.save(type, code, input);
    }

    private void delete(Table<?> type, String code) {
        account.requireAdmin();
        catalog.delete(type, code);
    }

    @GET @Path("currencies")
    public List<Currency> currencies() {
        return catalog.list(CURRENCIES);
    }

    @GET @Path("currencies/{code}")
    public Currency getCurrency(@PathParam("code") String code) {
        return catalog.get(CURRENCIES, code);
    }

    @POST @Path("currencies")
    public RestResponse<Currency> createCurrency(Currency input) {
        return create(CURRENCIES, input);
    }

    @PUT @Path("currencies/{code}")
    public Currency replaceCurrency(@PathParam("code") String code, Currency input) {
        return replace(CURRENCIES, code, input);
    }

    @DELETE @Path("currencies/{code}")
    public void deleteCurrency(@PathParam("code") String code) {
        delete(CURRENCIES, code);
    }

    @GET @Path("countries")
    public List<Country> countries() {
        return catalog.list(COUNTRIES);
    }

    @GET @Path("countries/{code}")
    public Country getCountry(@PathParam("code") String code) {
        return catalog.get(COUNTRIES, code);
    }

    @POST @Path("countries")
    public RestResponse<Country> createCountry(Country input) {
        return create(COUNTRIES, input);
    }

    @PUT @Path("countries/{code}")
    public Country replaceCountry(@PathParam("code") String code, Country input) {
        return replace(COUNTRIES, code, input);
    }

    @DELETE @Path("countries/{code}")
    public void deleteCountry(@PathParam("code") String code) {
        delete(COUNTRIES, code);
    }

    @GET @Path("sectors")
    public List<Sector> sectors() {
        return catalog.list(SECTORS);
    }

    @GET @Path("sectors/{code}")
    public Sector getSector(@PathParam("code") String code) {
        return catalog.get(SECTORS, code);
    }

    @POST @Path("sectors")
    public RestResponse<Sector> createSector(Sector input) {
        return create(SECTORS, input);
    }

    @PUT @Path("sectors/{code}")
    public Sector replaceSector(@PathParam("code") String code, Sector input) {
        return replace(SECTORS, code, input);
    }

    @DELETE @Path("sectors/{code}")
    public void deleteSector(@PathParam("code") String code) {
        delete(SECTORS, code);
    }

    @GET @Path("industries")
    public List<Industry> industries() {
        return catalog.list(INDUSTRIES);
    }

    @GET @Path("industries/{code}")
    public Industry getIndustry(@PathParam("code") String code) {
        return catalog.get(INDUSTRIES, code);
    }

    @POST @Path("industries")
    public RestResponse<Industry> createIndustry(Industry input) {
        return create(INDUSTRIES, input);
    }

    @PUT @Path("industries/{code}")
    public Industry replaceIndustry(@PathParam("code") String code, Industry input) {
        return replace(INDUSTRIES, code, input);
    }

    @DELETE @Path("industries/{code}")
    public void deleteIndustry(@PathParam("code") String code) {
        delete(INDUSTRIES, code);
    }

    @GET @Path("providers")
    public List<DataProvider> providers() {
        return catalog.list(PROVIDERS);
    }

    @GET @Path("providers/{code}")
    public DataProvider getDataProvider(@PathParam("code") String code) {
        return catalog.get(PROVIDERS, code);
    }

    @POST @Path("providers")
    public RestResponse<DataProvider> createDataProvider(DataProvider input) {
        return create(PROVIDERS, input);
    }

    @PUT @Path("providers/{code}")
    public DataProvider replaceDataProvider(@PathParam("code") String code, DataProvider input) {
        return replace(PROVIDERS, code, input);
    }

    @DELETE @Path("providers/{code}")
    public void deleteDataProvider(@PathParam("code") String code) {
        delete(PROVIDERS, code);
    }

    @GET @Path("exchanges")
    public List<Exchange> exchanges() {
        return catalog.list(EXCHANGES);
    }

    @GET @Path("exchanges/{code}")
    public Exchange getExchange(@PathParam("code") String code) {
        return catalog.get(EXCHANGES, code);
    }

    @POST @Path("exchanges")
    public RestResponse<Exchange> createExchange(Exchange input) {
        return create(EXCHANGES, input);
    }

    @PUT @Path("exchanges/{code}")
    public Exchange replaceExchange(@PathParam("code") String code, Exchange input) {
        return replace(EXCHANGES, code, input);
    }

    @DELETE @Path("exchanges/{code}")
    public void deleteExchange(@PathParam("code") String code) {
        delete(EXCHANGES, code);
    }
}
