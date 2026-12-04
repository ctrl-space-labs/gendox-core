package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.OrganizationProfileConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.OrganizationProfileProjectAgentDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.OrganizationDidDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.WalletKeyDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.OrganizationCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.ProjectCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.UserOrganizationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.OrganizationPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.OrganizationRolesConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ModelUsageDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationDailyUsageRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class OrganizationService {

    private static final Logger logger = LoggerFactory.getLogger(OrganizationService.class);

    private OrganizationRepository organizationRepository;
    private UserOrganizationService userOrganizationService;
    private OrganizationDidService organizationDidService;
    private WalletKeyService walletKeyService;
    private TypeService typeService;
    private ProjectService projectService;
    private AuditLogsService auditLogsService;
    private OrganizationProfileConverter organizationProfileConverter;
    private ApiKeyService apiKeyService;
    private OrganizationDailyUsageRepository organizationDailyUsageRepository;

    @Value("${walt-id.default-key.type}")
    private String keyTypeName;
    @Value("${walt-id.default-key.size}")
    private Integer characterLength;


    @Autowired
    public OrganizationService(OrganizationRepository organizationRepository,
                               UserOrganizationService userOrganizationService,
                               OrganizationDidService organizationDidService,
                               WalletKeyService walletKeyService,
                               TypeService typeService,
                               ProjectService projectService,
                               AuditLogsService auditLogsService,
                               OrganizationProfileConverter organizationProfileConverter,
                               ApiKeyService apiKeyService,
                               OrganizationDailyUsageRepository organizationDailyUsageRepository) {
        this.organizationRepository = organizationRepository;
        this.userOrganizationService = userOrganizationService;
        this.organizationDidService = organizationDidService;
        this.walletKeyService = walletKeyService;
        this.typeService = typeService;
        this.projectService = projectService;
        this.auditLogsService = auditLogsService;
        this.organizationProfileConverter = organizationProfileConverter;
        this.apiKeyService = apiKeyService;
        this.organizationDailyUsageRepository = organizationDailyUsageRepository;

    }

    /**
     * The organization's usage per day, project and model, {@code from} and {@code to} included.
     */
    public List<ModelUsageDTO> getModelUsage(UUID organizationId, LocalDate from, LocalDate to) throws GendoxException {
        if (from.isAfter(to) || from.plusYears(1).isBefore(to)) {
            throw new GendoxException("INVALID_USAGE_RANGE", "The range must be at most a year, start date first", HttpStatus.BAD_REQUEST);
        }
        return organizationDailyUsageRepository.findModelUsage(organizationId, from, to).stream()
                .map(row -> new ModelUsageDTO((LocalDate) row[0], (UUID) row[1], (String) row[2], (String) row[3],
                        ((Number) row[4]).longValue(), ((Number) row[5]).longValue(), ((Number) row[6]).longValue(),
                        ((Number) row[7]).longValue(), (BigDecimal) row[8]))
                .toList();
    }

    /**
     * Get all organizations with default page size of 100
     *
     * @param criteria
     * @return
     */
    public Page<Organization> getAllOrganizations(OrganizationCriteria criteria) throws GendoxException {
        Pageable pageable = PageRequest.of(0, 100);
        return this.getAllOrganizations(criteria, pageable);
    }

    public Page<Organization> getAllOrganizations(OrganizationCriteria criteria, Pageable pageable) throws GendoxException {
        if (pageable == null) {
            throw new GendoxException("Pageable cannot be null", "pageable.null", HttpStatus.BAD_REQUEST);
        }

        return organizationRepository.findAll(OrganizationPredicates.build(criteria), pageable);
    }

    public Organization getById(UUID id) throws GendoxException {
        return organizationRepository.findById(id)
                .orElseThrow(() -> new GendoxException("ORGANIZATION_NOT_FOUND", "Organization not found with id: " + id, HttpStatus.NOT_FOUND));
    }



    public Organization createOrganization(Organization organization, UUID ownerUserId) throws GendoxException {

        if (organization.getId() != null) {
            throw new GendoxException("NEW_ORGANIZATION_ID_IS_NOT_NULL", "Organization id must be null", HttpStatus.BAD_REQUEST);
        }

        organization = organizationRepository.save(organization);

        final String organizationId = organization.getId().toString();
        logger.debug("Organization created with id: " + organizationId);

        userOrganizationService.createUserOrganization(ownerUserId, organization.getId(), OrganizationRolesConstants.OWNER);

        Type walletKeyType = typeService.getKeyTypeByName(keyTypeName);

        WalletKeyDTO walletKeyDTO = WalletKeyDTO.builder()
                .organizationId(organization.getId())
                .keyType(walletKeyType)
                .characterLength(characterLength)
                .build();
        WalletKey walletKey = walletKeyService.createWalletKey(walletKeyDTO);

        OrganizationDid organizationDid = organizationDidService.createOrganizationDid(OrganizationDidDTO.builder()
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .organizationId(organization.getId())
                .keyId(walletKey.getId())
                .build(), "key");

        logger.debug("OrganizationDid created with id: " + organizationDid.getId());
        logger.debug("WalletKey created with id: " + walletKey.getId());
        logger.debug("OrganizationDid created with kid: " + organizationDid.getKeyId());
        logger.debug("OrganizationDid created with did: " + organizationDid.getDid());


        return organization;
    }

    public Organization updateOrganization(Organization organization) throws Exception {
        UUID organizationId = organization.getId();
        Organization existingOrganization = this.getById(organizationId);


        // Update the properties of the existingOrganization with the values from the updated organization
        existingOrganization.setName(organization.getName());
        existingOrganization.setAddress(organization.getAddress());
        existingOrganization.setPhone(organization.getPhone());
        // Left out (as older clients send it) keeps the tax ID; an empty one clears it
        if (organization.getTaxId() != null) {
            String taxId = organization.getTaxId().strip();
            if (taxId.length() > 64) {
                throw new GendoxException("TAX_ID_TOO_LONG", "The tax ID can be at most 64 characters", HttpStatus.BAD_REQUEST);
            }
            existingOrganization.setTaxId(taxId.isEmpty() ? null : taxId);
        }
        existingOrganization.setDisplayName(organization.getDisplayName());


        //save the update organization
        existingOrganization = organizationRepository.save(existingOrganization);

        return existingOrganization;

    }

    public void deactivateOrganization(UUID organizationId) throws GendoxException {

        Organization organization = getById(organizationId);

        deactivateAllOrgProjects(organizationId);
        userOrganizationService.deleteAllUserOrganizationsByOrganizationId(organizationId);
        clearOrgData(organization);
        Type deleteOrganizationType = typeService.getAuditLogTypeByName("DELETE_ORGANIZATION");
        AuditLogs deleteOrganizationAuditLogs = auditLogsService.createDefaultAuditLogs(deleteOrganizationType);
        deleteOrganizationAuditLogs.setOrganizationId(organizationId);
        auditLogsService.saveAuditLogs(deleteOrganizationAuditLogs);

        // Delete other associated data
        organizationDidService.deleteOrganizationDidByOrganizationId(organizationId);
        walletKeyService.deleteWalletKeyByOrganizationId(organizationId);

        // Clear organization data and save the changes
        organizationRepository.save(organization);
    }


    private void deactivateAllOrgProjects(UUID organizationId) throws GendoxException {

        ProjectCriteria criteria = new ProjectCriteria();
        criteria.setOrganizationId(organizationId.toString());

        // every page, not only the first: an organization with more agents than a page leaves none of them active, and
        // no member behind. Their ids are read first, so deactivating them does not move the pages being read.
        List<UUID> projectIds = new ArrayList<>();
        Page<Project> page;
        int number = 0;
        do {
            page = projectService.getAllProjects(criteria, PageRequest.of(number++, 100));
            page.getContent().forEach(project -> projectIds.add(project.getId()));
        } while (page.hasNext());

        for (UUID projectId : projectIds) {
            projectService.deactivateProject(projectId);
        }
    }

    private void clearOrgData(Organization organization) {
        organization.setName("DEACTIVATED");
        organization.setDisplayName(null);
        organization.setAddress(null);
        organization.setPhone(null);
        organization.setTaxId(null);
        organization.setDeveloperEmail(null);
        organization.setUpdatedAt(null);
        organization.setCreatedAt(null);
        organization.setActive(false);

    }

    public UserProfile getOrganizationProfileByApiKey(String apiKey) throws GendoxException {

        UUID organizationId = apiKeyService.getOrganizationIdByApiKey(apiKey);

        return getOrganizationProfileById(organizationId, apiKey);
    }


    /**
     * Get organization profile to be used when API key is used for authentication, instead of JWT
     *
     * @param organizationId the organization id
     * @return
     * @throws GendoxException
     */
//    TODO add evict cash upon key update for
//    @Cacheable(value = "OrganizationProfileByApiKey", keyGenerator = "gendoxKeyGenerator")
    public UserProfile getOrganizationProfileById(UUID organizationId, String apiKeyStr) throws GendoxException {

        // TODO construct user profile similar to to user with role 'roleType' in the organization
        List<OrganizationProfileProjectAgentDTO> rawOrganizationProfile =
                organizationRepository.findRawOrganizationProfileById(organizationId, ApiKey.hashOf(apiKeyStr));

        UserProfile userProfile = organizationProfileConverter.toDTO(rawOrganizationProfile);


//        throw new NotImplementedException("Not implemented yet");
        return userProfile;
    }

}
